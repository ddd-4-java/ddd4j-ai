"""可选浏览器验收。始终创建临时合成批次，不读取任何现有工作区或模型。"""

import argparse
import os
import threading
from pathlib import Path
from tempfile import TemporaryDirectory

from corpus import load_bundle
from history import key_from
from history_demo import CUTOFF, demo
from playwright.sync_api import expect, sync_playwright
from studio import Studio
from workbench import server


def exercise(browser, url):
    page = browser.new_page(viewport={"width": 1280, "height": 1024})
    errors = []
    page.on("pageerror", lambda error: errors.append(type(error).__name__))
    page.goto(url)
    find = page.locator
    expect(find("#progress-text")).to_have_text("41 / 44")

    def view(name):
        find(f'button[data-view="{name}"]').click()

    def pane(name):
        find(f'button[data-pane="{name}"]').click()

    def pick(text):
        find("#list .item").filter(has_text=text).first.click()

    def publish(number, count):
        view("versions")
        find("#publish").click()
        expect(find("#confirm-text")).to_contain_text(f"{count} 条训练样本、11 条留出题")
        find("#commit").click()
        expect(find("#version-info")).to_contain_text(f"v{number:04d}")

    stale = browser.new_page()
    stale.goto(url)
    expect(stale.locator("#count")).to_have_text("44")
    publish(1, 22)
    stale.locator("#pending").click()
    expect(stale.locator("#problem")).to_contain_text("其他页面已更新")
    stale.close()
    view("review")
    pick("我买的东西还没收到")
    expect(find("#messages")).to_contain_text("【订单】")
    find("#mode").click()
    find("#rewrite").fill("保证送达。【事实】")
    find("#approve").click()
    expect(find("#problem")).to_contain_text("改写片段")
    find("#rewrite").fill("您好！感谢您的耐心等待。【时效】另外，【物流】")
    expect(find("#answer")).to_contain_text("另外，运单")
    find("#reset").click()
    find("#opening").select_option(label="感谢您的耐心等待。")
    find("#structure").select_option(label="先时效，再物流")
    find('[data-cause="missing"]').click()
    expect(find("#answer")).to_contain_text("感谢您的耐心等待。")
    find("#approve").click()
    expect(find("#decision")).to_have_text("通过")

    page.set_viewport_size({"width": 768, "height": 1024})
    pane("queue")
    pick("我想知道预售订单")
    expect(find("#intent")).to_have_value("order")
    find("#intent").select_option("presale")
    find("#style").select_option("polite")
    find('[data-cause="intent"]').click()
    expect(find("#answer")).to_contain_text("预售未发货")
    find("#approve").click()
    expect(find("#decision")).to_have_text("通过")

    page.set_viewport_size({"width": 390, "height": 884})
    pane("queue")
    find("#grade").select_option("D")
    find("#list .item").click()
    expect(find("#messages")).to_contain_text("隔离")
    pane("queue")
    find("#grade").select_option("C")
    pick("配送延迟")
    pane("editor")
    expect(find("#approve")).to_be_disabled()
    find("#reject").click()
    expect(find("#problem")).to_contain_text("至少一项")
    find('[data-cause="quality"]').click()
    find("#reject").click()
    expect(find("#decision")).to_have_text("拒绝")
    publish(2, 24)
    expect(find("#version-info .snapshot")).to_have_count(6)
    expect(find("#publish")).to_be_disabled()
    page.reload()
    expect(find("#progress-text")).to_have_text("44 / 44")
    for w, h in [(390, 884), (768, 1024), (1280, 1024)]:
        page.set_viewport_size({"width": w, "height": h})
        for name in ("versions", "evaluation", "review"):
            view(name)
            assert page.evaluate(
                """[...document.querySelectorAll("main:not([hidden]), .table-wrap")]
                   .every(e => e.scrollWidth <= e.clientWidth + 1)"""
            ), (name, w)
    assert not errors, errors


def verify(root, executable):
    fixtures = root / "demo"
    demo(fixtures)
    key = key_from(fixtures / "demo.key")
    desk = Studio.create(root / "desk", fixtures / "workbench.jsonl", key, CUTOFF)
    with server(desk, 0) as site:
        thread = threading.Thread(target=site.serve_forever, daemon=True)
        thread.start()
        try:
            with sync_playwright() as pw:
                browser = pw.chromium.launch(
                    executable_path=executable,
                    headless=True,
                    args=["--disable-background-networking", "--no-first-run"],
                )
                try:
                    exercise(browser, f"http://127.0.0.1:{site.server_port}/")
                finally:
                    browser.close()
        finally:
            site.shutdown()
            thread.join()
    v1, v2 = [load_bundle(desk.home / "versions" / v, key) for v in ("v0001", "v0002")]
    assert v1.holdout == v2.holdout
    assert len(v1.train) == 22 and len(v2.train) == 24
    assert any(r["answer"].startswith("感谢您的耐心等待。") for r in v2.train)
    assert desk.state()["versions"][-1]["causes"] == {"intent": 1, "missing": 1, "quality": 1}
    print("通过三种视口、并发冲突、复核、改写、归因、版本切分与留出冻结检查。")


if __name__ == "__main__":
    os.umask(0o077)
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument(
        "--chrome", help="已有 Chrome 可执行文件路径，省略则使用已安装的 Playwright Chromium"
    )
    with TemporaryDirectory() as folder:
        verify(Path(folder), cli.parse_args().chrome)
