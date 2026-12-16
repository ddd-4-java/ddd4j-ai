package io.ddd4j.ai.samples.integrated;

import io.ddd4j.ai.extension.agent.service.AgentService;
import io.ddd4j.ai.extension.agent.service.AgentTask;
import io.ddd4j.ai.extension.asr.service.AsrService;
import io.ddd4j.ai.extension.asr.service.AudioFormat;
import io.ddd4j.ai.extension.asr.service.impl.WhisperCliAsrService;
import io.ddd4j.ai.extension.document.DocumentReader;
import io.ddd4j.ai.extension.mcp.service.McpToolProvider;
import io.ddd4j.ai.extension.mcp.service.ToolDefinition;
import io.ddd4j.ai.extension.ocr.service.Invoice;
import io.ddd4j.ai.extension.ocr.service.VisionOcrService;
import io.ddd4j.ai.extension.rag.service.GroundedRagService;
import io.ddd4j.ai.extension.rag.service.RagAnswer;
import io.ddd4j.ai.extension.rag.service.RagQuestion;
import io.ddd4j.ai.extension.rag.service.RagService;
import io.ddd4j.ai.extension.tts.service.TtsService;
import io.ddd4j.ai.extension.tts.service.impl.LocalSayTtsService;
import io.ddd4j.ai.samples.integrated.chatmemsse.ChatMemorySseSample;
import io.ddd4j.ai.samples.integrated.orchestration.OrchestrationSample;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.document.Document;
import org.springframework.context.ApplicationContext;
import org.springframework.util.Assert;
import tools.jackson.databind.json.JsonMapper;

import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** 只在被选中时访问相应文件、模型或 MCP 服务。 */
final class BusinessScenarios {
    private BusinessScenarios() {
    }

    static void run(ApplicationContext context, String[] args, File file) throws Exception {
        switch (args[0]) {
            case "enterprise":
            case "learn":
                learn(context, args, file);
                break;
            case "invoice":
                Assert.isTrue(args.length > 1 && args.length <= 9, "请提供 1 到 8 张票据图片");
                VisionOcrService ocr = new VisionOcrService(context.getBean(ChatModel.class));
                List<Invoice> invoices = new ArrayList<>();
                for (int i = 1; i < args.length; i++) {
                    invoices.add(ocr.invoice(Path.of(args[i])));
                }
                BigDecimal total = sum(invoices);
                invoices.forEach(item -> System.out.printf("%s %s %s %s%n", item.getInvoiceNumber(),
                        item.getSeller(), item.getDate(), item.getAmount().toPlainString()));
                System.out.println("合计 " + total.toPlainString());
                break;
            case "orders":
                orders(context.getBean(McpToolProvider.class), context.getBean(AgentService.class),
                        context.getBean(GroundedRagService.class));
                break;
            case "daily":
                String scheduled = context.getEnvironment().getProperty("DAILY_AT");
                if (Objects.nonNull(scheduled)) {
                    ZoneId zone = ZoneId.systemDefault();
                    LocalDateTime next = nextRun(scheduled, LocalDateTime.now(zone));
                    System.out.println("下次执行 " + next.atZone(zone));
                    // 一次性触发，等待期间不读取资料，进程中断即取消。
                    TimeUnit.MILLISECONDS.sleep(Duration.between(Instant.now(),
                            next.atZone(zone).toInstant()).toMillis());
                }
                String notes = context.getBean(DocumentReader.class).read(file).fullMarkdown();
                Assert.hasText(notes, "日报输入没有可用文字");
                System.out.println(context.getBean(OrchestrationSample.class).daily(notes));
                break;
            case "voice":
                Assert.isTrue(args.length == 3, "voice 输入.wav 输出.aiff 或输出.mp3");
                boolean local = localOutput(context.getEnvironment().getProperty("VOICE_ENGINE", "say"), args[2]);
                Path output = Path.of(args[2]);
                Assert.isTrue(Files.notExists(output), "目标文件已存在");
                AsrService asr = new WhisperCliAsrService(
                        Path.of(context.getEnvironment().getRequiredProperty("WHISPER_CLI")),
                        Path.of(context.getEnvironment().getRequiredProperty("WHISPER_MODEL")));
                TtsService engine = local ? new LocalSayTtsService() : context.getBean("edgeTtsService", TtsService.class);
                McpToolProvider tools = System.getenv().containsKey("MCP_PORT") ? context.getBean(McpToolProvider.class) : null;
                byte[] audio = voice(file, asr, context.getBean(AgentService.class), engine,
                        context.getEnvironment().getProperty("TTS_VOICE", local ? "Tingting" : "zh-CN-XiaoxiaoNeural"), tools);
                Files.write(output, audio, StandardOpenOption.CREATE_NEW);
                System.out.println("生成语音字节数 " + audio.length);
                break;
            default:
                throw new IllegalArgumentException("未知综合场景");
        }
    }

    private static void learn(ApplicationContext context, String[] args, File file) throws Exception {
        String content = context.getBean(DocumentReader.class).read(file).fullMarkdown();
        Assert.hasText(content, "文档为空");
        RagService rag = context.getBean(RagService.class);
        Assert.isTrue(rag instanceof GroundedRagService, "此检索实现不支持引用");
        rag.ingest(List.of(new Document(content, Map.of("tenantId", "demo", "category", "handbook",
                "knowledgeId", "course", "source", file.getName()))));
        String question = args.length >= 3 ? args[2] : "杭州仓现货发货时效是多少？";
        RagAnswer answer = ((GroundedRagService) rag).queryWithSources(
                new RagQuestion(question, "demo", "course", "handbook", 4, 0));
        System.out.println(JsonMapper.builder().build().writeValueAsString(answer));
        if ("learn".equals(args[0]) && answer.isSupported()) {
            ChatMemorySseSample tutor = context.getBean(ChatMemorySseSample.class);
            String session = UUID.randomUUID().toString();
            try {
                System.out.println(tutor.multiTurn(session, "仅根据下面的原文出一道简答题，不给答案。\n" + answer.getAnswer()));
                if (args.length == 4) {
                    System.out.println(tutor.multiTurn(session, "我的答案是：" + args[3] + "。对照原文指出遗漏。"));
                }
            } finally {
                tutor.clearMemory(session);
            }
        }
    }

    private static String orderFacts(McpToolProvider tools) throws Exception {
        Set<String> names = new HashSet<>(tools.availableTools().stream().map(ToolDefinition::name).toList());
        Assert.state(names.containsAll(Set.of("local_order", "local_logistics")), "订单 MCP 服务未就绪");
        Map<String, Object> input = Map.of("orderId", "ORD-1001");
        Object order = tools.invokeTool("local_order", input);
        Object logistics = tools.invokeTool("local_logistics", input);
        return order + "\n" + logistics;
    }

    private static void orders(McpToolProvider tools, AgentService assistant, GroundedRagService rag) throws Exception {
        String facts = orderFacts(tools);
        rag.ingest(List.of(new Document("杭州仓的现货订单在付款后 48 小时内发货。", Map.of("tenantId", "demo",
                "knowledgeId", "orders", "category", "policy", "source", "发货规则"))));
        RagAnswer policy = rag.queryWithSources(new RagQuestion("杭州仓现货发货时效是多少？",
                "demo", "orders", "policy", 1, 0));
        System.out.println(JsonMapper.builder().build().writeValueAsString(policy));
        String session = UUID.randomUUID().toString();
        System.out.println("订单与物流 " + facts);
        System.out.println(assistant.execute(new AgentTask("仅根据以下工具结果回答订单进度，保留单号。规则仅作补充。\n"
                + facts + "\n" + (policy.isSupported() ? policy.getAnswer() : ""), Map.of(), session, "order-demo")).output());
        System.out.println(assistant.execute(new AgentTask("刚才订单的物流单号是什么？",
                Map.of(), session, "order-demo")).output());
    }

    static BigDecimal sum(List<Invoice> invoices) {
        Set<String> seen = new HashSet<>();
        BigDecimal result = BigDecimal.ZERO;
        for (Invoice invoice : invoices) {
            Assert.isTrue(seen.add(invoice.getInvoiceNumber()), "检测到重复票据");
            result = result.add(invoice.getAmount());
        }
        return result;
    }

    static LocalDateTime nextRun(String at, LocalDateTime now) {
        LocalDateTime target = now.toLocalDate().atTime(LocalTime.parse(at));
        return target.isAfter(now) ? target : target.plusDays(1);
    }

    static boolean localOutput(String engine, String output) {
        boolean local = "say".equals(engine);
        Assert.isTrue(local || "edge".equals(engine), "VOICE_ENGINE 只接受 say 或 edge");
        Assert.isTrue(output.endsWith(local ? ".aiff" : ".mp3"), "say 使用 .aiff，edge 使用 .mp3");
        return local;
    }

    static byte[] voice(File file, AsrService asr, AgentService agent, TtsService speech, String voice,
                        McpToolProvider tools) throws Exception {
        String text = asr.transcribe(file, AudioFormat.wav44100Stereo16());
        Assert.hasText(text, "没有识别出语音");
        System.out.println("转写 " + text);
        String facts = Objects.isNull(tools) ? "无订单数据，请勿编造物流信息。" : "当前演示订单的工具结果如下。\n" + orderFacts(tools);
        System.out.println(facts);
        String answer = agent.execute(AgentTask.of("只用一句简短中文回答，物流状态必须依据工具结果。\n"
                + facts + "\n用户问题：" + text)).output();
        Assert.hasText(answer, "模型没有回答");
        Assert.isTrue(answer.length() <= 500, "回答过长，未发送到语音合成服务");
        System.out.println("回答 " + answer);
        byte[] audio = speech.synthesize(answer, voice);
        Assert.state(Objects.nonNull(audio) && audio.length > 0, "没有生成音频");
        return audio;
    }
}
