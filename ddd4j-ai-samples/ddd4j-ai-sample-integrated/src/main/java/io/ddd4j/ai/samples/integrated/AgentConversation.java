package io.ddd4j.ai.samples.integrated;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.springframework.util.Assert;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 同一次调用的多轮提问复用会话，只连接本机的四个独立应用。 */
final class AgentConversation {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final String origin;
    private final String session = "/sessions/" + UUID.randomUUID();

    private AgentConversation(int port) {
        int selected = Integer.parseInt(System.getenv().getOrDefault("AGENT_PORT", Integer.toString(port)));
        Assert.isTrue(selected > 0 && selected <= 65535, "端口范围错误");
        origin = "http://127.0.0.1:" + selected;
    }

    static void run(String[] args) throws Exception {
        switch (args[0]) {
            case "hotel":
                AgentConversation hotel = new AgentConversation(18081);
                hotel.ask("search_hotels", "请调用 search_hotels 查北京有游泳池的酒店。");
                hotel.ask("search_hotels", "请在上一轮条件上再加每晚不高于500元，调用 search_hotels 查询。");
                break;
            case "analytics":
                new AgentConversation(18083).ask("run_query_plan",
                        "请调用 run_query_plan 查询 orders，dimensions 为 product 和 month，metrics 为 sales_amount 和 refund_rate，chart 为 line，limit 为 10。");
                break;
            case "review":
                AgentConversation review = new AgentConversation(18082);
                review.ask("read_file", "请调用 read_file 读取 ImportReader.java。仅复述带行号的源码，暂不评审。");
                review.ask("add_finding", "只读审查刚才的 ImportReader.java。定位资源泄漏和空文件空指针，"
                        + "按竖线左侧的实际行号分别调用 add_finding，记录文件名、原因和修复建议。"
                        + "资源泄漏标在创建资源的行，空指针标在调用 trim 的行。不要把方法声明行当作缺陷位置。");
                review.ask("list_findings", "调用 list_findings 核对两项问题及评分。");
                break;
            case "assistant":
                new AgentConversation(18084).ask("read_memory", args.length == 2 ? args[1] :
                        "请读取长期偏好 read_memory 和项目资料 project.md，按偏好总结当前待办。");
                break;
            default:
                throw new IllegalArgumentException("未知客户端场景");
        }
    }

    private String exchange(String route, Map<String, String> input) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(origin + "/api" + route))
                .header("Origin", origin).timeout(Duration.ofSeconds(260));
        if (!input.isEmpty()) {
            request.header("Content-Type", "application/json").POST(
                    HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(input)));
        }
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        Assert.state(response.statusCode() == 200, "本地智能体请求失败 " + response.statusCode());
        return response.body();
    }

    private void ask(String required, String question) throws Exception {
        JsonNode info = JSON.readTree(exchange("/info", Map.of()));
        Assert.state(info.path("tools").valueStream().anyMatch(t -> required.equals(t.asString())),
                "请启动目标应用并选择正确场景，缺少工具 " + required);
        String stream = exchange(session + "/messages", Map.of("text", question));
        System.out.println(result(stream, required));
        JsonNode pending = JSON.readTree(exchange(session + "/pending", Map.of()));
        if (pending.hasNonNull("token")) {
            System.out.println(pending.path("preview").asString());
            System.out.println("输入 yes 确认，其他输入取消。");
            String line = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)).readLine();
            String decision = "yes".equals(line) ? "approve" : "cancel";
            System.out.println(JSON.readTree(exchange(session + "/decision", Map.of(
                    "token", pending.path("token").asString(), "decision", decision))).path("result").asString());
        }
    }

    static String result(String stream, String required) {
        String answer = "";
        boolean success = false;
        boolean done = false;
        StringBuilder evidence = new StringBuilder();
        for (String line : stream.lines().toList()) {
            if (!line.startsWith("data:")) {
                continue;
            }
            JsonNode event = JSON.readTree(line.substring(5).strip());
            String type = event.path("type").asString("");
            String value = event.path("value").asString("");
            Assert.state(!done && !"error".equals(type), "模型流异常");
            if ("done".equals(type)) {
                done = true;
            } else if ("answer".equals(type)) {
                answer = value;
            } else if (required.equals(event.path("name").asString(""))) {
                if ("output".equals(type)) {
                    evidence.append(value);
                }
                if ("tool".equals(type) && "SUCCESS".equals(value)) {
                    success = true;
                }
            }
        }
        Assert.state(done && success && !answer.isBlank() && !evidence.isEmpty(),
                "回答缺少成功调用 " + required + " 的证据");
        return required + " " + evidence + System.lineSeparator() + answer;
    }
}
