// Adapted from AgentScope Session Chat, Apache-2.0.
const $ = id => document.getElementById(id);
let session, info, sessions, pending, busy = false;
let storage = 'ddd4j.agents.' + location.port;
const short = value => value ? value.slice(0, 8) : '—';
const path = () => `/api/sessions/${encodeURIComponent(session)}`;

async function request(url, body) {
    const response = await fetch(url, body === undefined ? {} : {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body)
    });
    const data = await response.json();
    if (!response.ok) throw new Error(data.error || data.message || `HTTP ${response.status}`);
    return data;
}
function notice(error) { $('notice').textContent = error?.message || error || ''; }
function bubble(role, value, className = role) {
    const node = document.createElement('article');
    node.className = `message ${className}`;
    const label = document.createElement('div'); label.className = 'role'; label.textContent = role;
    const content = document.createElement('div'); content.className = 'text';
    if (className !== 'assistant') content.textContent = value;
    else {
        // 使用文本节点渲染模型内容，不插入原始 HTML。
        for (const line of value.split('\n')) {
            const part = element(/^#{1,5} /.test(line) ? 'h3' : 'div', '');
            for (const token of line.replace(/^#{1,5} /,'').split(/(\*\*[^*]+\*\*)/g)) {
                if (token.startsWith('**')) part.append(element('strong',token.slice(2,-2)));
                else part.append(token);
            }
            if (!line.trim()) part.className = 'gap';
            content.append(part);
        }
    }
    node.append(label, content);
    return node;
}

function element(tag, text, cls) {
    const e = document.createElement(tag);
    e.textContent = text;
    if (cls) e.className = cls;
    return e;
}
function button(text, fn, cls) {
    const b = element('button', text, cls);
    b.type = 'button';
    if (cls === 'starter') b.disabled = busy;
    b.onclick = fn;
    return b;
}
function save() {
    try { localStorage.setItem(storage, JSON.stringify({session, sessions})); }
    catch { notice('本地历史空间不足，请清理本站历史。'); }
}
function lock(value) {
    busy = value;
    $('send').disabled = value || !!pending;
    for (const button of document.querySelectorAll('.starter, #examples button, #pending button')) {
        button.disabled = value;
    }
    $('sessions').disabled = $('new-session').disabled = value;
    $('status').textContent = value ? '执行中' : pending ? '待确认' : '就绪';
}
function pick(text) {
    if (busy) return;
    $('prompt').value = text;
    $('prompt').focus();
}
function drawList() {
    $('sessions').replaceChildren(...Object.entries(sessions).reverse().map(([id, items]) =>
        new Option(items[0]?.text.slice(0,16) || '新会话', id, false, id === session)));
    $('sessions').size = innerWidth < 641 ? 1 : 6;
    $('session-label').textContent = '会话 ' + short(session);
}
const log = [];
const charts = new Set();
function clearCharts() {
    for (const entry of charts) {
        entry.observer.disconnect();
        entry.chart.dispose();
    }
    charts.clear();
}
function clearTrace() {
    log.length = 0;
    $('trace').replaceChildren();
    $('calls').textContent = '0';
    $('tokens').textContent = $('elapsed').textContent = '—';
}
function scroll() {
    $('messages').scrollTop = $('messages').scrollHeight;
}
function record(role, text, cls) {
    sessions[session].push({role,text,cls});
    $('messages').append(bubble(role, text, cls));
    save();
    scroll();
}
async function approval() {
    const id = session;
    const item = await request(path() + '/pending');
    if (id !== session) return;
    pending = item.token ? item : null;
    $('pending').hidden = !pending;
    if (!pending) return;
    async function decide(decision) {
        if (busy) return;
        lock(true);
        try {
            const data = await request(path() + '/decision', {token:item.token, decision});
            record('执行结果', data.result, 'tool');
        } catch (err) {
            notice('执行失败或确认已过期，请检查工作区和依赖后重新提交。');
        } finally {
            try { await approval(); } catch (err) { notice(err); }
            lock(false);
        }
    }
    $('pending').replaceChildren(element('strong','待确认 · 10 分钟内有效'), element('pre',item.preview),
        button('确认执行',()=>decide('approve'),'primary'),button('取消',()=>decide('cancel')));
}
async function select(id) {
    if (busy) return;
    session = id;
    sessions[id] ??= [];
    lock(true);
    save(); drawList(); clearTrace(); notice('');
    $('prompt').value = '';
    clearCharts();
    $('messages').replaceChildren();
    pending = null;
    $('pending').hidden = true;
    if (sessions[id].length) {
        for (const {role,text,cls} of sessions[id]) {
            if (cls === 'chart') showChart(text);
            else if (cls === 'hotels') showHotels(text);
            else $('messages').append(bubble(role,text,cls));
        }
    } else {
        const box = element('div','','welcome');
        box.append(element('h2',info.title + '，开始一次任务'),element('p','选择问题填入输入框，编辑后发送。'));
        for (const prompt of info.examples) box.append(button(prompt,()=>pick(prompt),'starter'));
        $('messages').append(box);
    }
    scroll();
    try { await approval(); } catch (err) { notice(err); }
    lock(false);
}
function showTrace(event) {
    if (event.type === 'call') {
        const row = {name:event.name, input:'', output:'', status:'执行中'};
        log.push(row);
        const b = button('',()=>{
            $('payload').textContent = row.name + '\n\n输入\n' + row.input + '\n\n结果\n' + row.output;
            $('detail').showModal();
        });
        row.badge = element('span',row.status);
        b.append(element('span',String(log.length).padStart(2,'0'),'seq'),element('span',event.name,'event'),row.badge);
        const li = element('li','');
        li.append(b); $('trace').append(li);
        $('calls').textContent = log.length;
        return;
    }
    const row = event.type === 'args' ? log.at(-1) :
        log.find(x=>x.name===event.name && x.status==='执行中');
    if (!row) return;
    if (event.type === 'args') row.input += event.value;
    if (event.type === 'output') row.output += event.value;
    if (event.type === 'tool') {
        row.status = event.value;
        row.badge.textContent = event.value === 'SUCCESS' ? '完成' : event.value;
        if (event.value === 'SUCCESS') {
            const kind = graphicNames.has(event.name) ? 'chart' : hotelNames.has(event.name) ? 'hotels' : '';
            if (kind && (kind === 'chart' ? showChart(row.output) : showHotels(row.output))) {
                sessions[session].push({cls:kind,text:row.output});
                save();
            }
        }
    }
}
const graphicNames = new Set(['run_sql_preview', 'run_query_plan', 'redraw_chart']);
const hotelNames = new Set(['search_hotels', 'search_by_facilities', 'find_near_subway', 'get_hotel_detail', 'compare_hotels']);
function showHotels(output) {
    let hotels;
    try { ({hotels} = JSON.parse(output)); } catch { return false; }
    if (!Array.isArray(hotels)) return false;
    const cards = element('section', '', 'hotels');
    if (!hotels.length) cards.append(element('p','没有符合全部条件的酒店。可以调整预算、评分或设施。'));
    for (const hotel of hotels) {
        const card = element('article', '', 'hotel-card');
        const price = typeof hotel.price === 'number' ? '¥' + hotel.price : '价格未知';
        card.append(element('strong', hotel.name), element('span', price, 'hotel-price'),
            element('div', '#' + hotel.id + ' · ' + hotel.type + ' · 评分 ' + hotel.rating),
            element('div', hotel.address + ' · ' + hotel.subway),
            element('p', hotel.facilities.join(' · ')),
            button('查看详情', () => pick('请查看编号 ' + hotel.id + ' 的酒店详情。')));
        cards.append(card);
    }
    $('messages').append(cards);
    return true;
}
const fieldLabels = {
    label:'分组', sales:'销售额', sales_amount:'销售额', refunds:'退款额', refund_amount:'退款额',
    refund_pct:'退款率', refund_rate:'退款率', product:'商品', month:'月份', warehouse:'仓库',
    order_count:'订单数', net_income:'实际收入', type:'酒店类型', price_band:'价格区间',
    avg_rating:'平均评分', avg_price:'均价', hotel_count:'酒店数'
};
const percent = field => ['refund_pct','refund_rate'].includes(field);
function showChart(output) {
    let data;
    try { data = JSON.parse(output); } catch { return false; }
    const {rows, dimensions = ['label'], metrics = ['sales','refunds','refund_pct']} = data;
    if (!Array.isArray(rows)) return false;
    if (!rows.length) {
        $('messages').append(element('p', '查询没有匹配记录，请调整筛选条件。'));
        return true;
    }
    const area = element('div','','chart');
    const container = element('div','','table-scroll');
    const table = element('table','','grid-data');
    const columns = [...dimensions, ...metrics];
    const header = table.insertRow();
    for (const column of columns) header.append(element('th', fieldLabels[column] || column));
    for (const row of rows) {
        const tr = table.insertRow();
        for (const key of columns) {
            const value = row[key];
            tr.append(element('td', value == null ? '—' : value + (percent(key) ? '%' : '')));
        }
    }
    container.append(table);
    $('messages').append(area,container);
    const draw = () => {
        if (!area.isConnected) return;
        const chart = window.echarts.init(area);
        const month = dimensions.includes('month');
        const grouped = dimensions.filter(d => d !== 'month');
        const key = r => grouped.map(d => r[d]).join(' · ');
        const names = month ? [...new Set(rows.map(r => r.month))].sort() : rows.map(key);
        const groups = month ? [...new Set(rows.map(key))] : [''];
        const hasPercent = metrics.some(percent);
        const separate = hasPercent && !metrics.every(percent);
        const axes = [{type:'value', axisLabel:{formatter: separate || !hasPercent ? '{value}' : '{value}%'}}];
        if (separate) axes.push({type:'value', axisLabel:{formatter:'{value}%'}, splitLine:{show:false}});
        const series = groups.flatMap(group => metrics.map(metric => ({
            name:(group ? group + ' · ' : '') + fieldLabels[metric], type:data.chart === 'line' ? 'line' : 'bar',
            yAxisIndex:separate && percent(metric) ? 1 : 0, barMaxWidth:48,
            data:month ? names.map(name => rows.find(r => r.month === name && key(r) === group)?.[metric] ?? null)
                : rows.map(r => r[metric])
        })));
        chart.setOption({grid:{left:8,top:48,right:12,bottom:14,containLabel:true},legend:{type:'scroll'},
            tooltip:{trigger:'axis',renderMode:'richText'},color:['#287967','#d18b35','#517ebc','#9c557e','#509f9b'],
            xAxis:{type:'category',data:names}, yAxis:axes, series});
        const observer = new ResizeObserver(()=>chart.resize());
        observer.observe(area);
        charts.add({chart,observer});
        scroll();
    };
    if (window.echarts) draw();
    else {
        const script = document.createElement('script');
        script.src = '/webjars/echarts/5.6.0/dist/echarts.min.js';
        script.onload = draw;
        script.onerror = ()=>{area.remove(); notice('图表资源加载失败，仍可查看结果表格。');};
        document.head.append(script);
    }
    return true;
}
async function submit(text) {
    lock(true); clearTrace(); notice('');
    $('messages').querySelector('.welcome')?.remove();
    record('你',text,'user'); drawList();
    const start = performance.now();
    const answer = bubble('智能体','正在处理…','preview');
    const value = answer.querySelector('.text');
    $('messages').append(answer);
    let reply = '', done = false, tokens = 0;
    try {
        const r = await fetch(path()+'/messages',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({text})});
        if (!r.ok) throw new Error('请求未完成 HTTP '+r.status);
        const reader = r.body.pipeThrough(new TextDecoderStream()).getReader();
        let buffer = '';
        while (true) {
            const chunk = await reader.read();
            if (chunk.done) break;
            const lines = (buffer + chunk.value).split('\n');
            buffer = lines.pop();
            for (const line of lines) {
                if (!line.startsWith('data:')) continue;
                const e = JSON.parse(line.slice(5));
                if (e.type === 'error') throw new Error(e.value);
                if (e.type === 'done') done = true;
                if (e.type === 'usage') $('tokens').textContent = (tokens += Number(e.value)) + ' tokens';
                if (e.type === 'text' || e.type === 'answer') {
                    reply = e.type === 'answer' ? e.value : reply + e.value;
                    value.textContent = reply;
                } else showTrace(e);
                scroll();
            }
        }
        if (!done || !reply.trim()) throw new Error('未收到完整回答，请检查所用模型。');
        answer.remove();
        record('智能体',reply,'assistant');
    } catch (err) {
        answer.remove();
        notice(err);
    } finally {
        $('elapsed').textContent = ((performance.now()-start)/1000).toFixed(1)+' s';
        try { await approval(); } catch (err) { notice(err); }
        lock(false);
    }
}
$('new-session').onclick = () => select(crypto.randomUUID());
$('sessions').onchange = () => select($('sessions').value);
$('close-detail').onclick = () => $('detail').close();
$('compose').onsubmit = event => {
    event.preventDefault();
    const text = $('prompt').value.trim();
    if (!text || busy || pending) return;
    $('prompt').value = '';
    submit(text);
};
$('prompt').onkeydown = e => {
    if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
        e.preventDefault(); $('compose').requestSubmit();
    }
};
try {
    info = await request('/api/info');
    $('model').textContent = info.model;
    document.title = $('title').textContent = info.title;
    for (const p of info.examples) $('examples').append(button(p,()=>pick(p)));
    for (const name of info.tools) $('tools').append(element('code',name));
    if (info.scope) storage += '.' + info.scope;
    const history = JSON.parse(localStorage.getItem(storage) || '{}');
    sessions = history.sessions || {};
    await select(history.session || crypto.randomUUID());
} catch (err) { notice(err); }
