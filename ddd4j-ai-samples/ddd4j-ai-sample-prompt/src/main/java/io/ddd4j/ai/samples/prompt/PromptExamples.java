package io.ddd4j.ai.samples.prompt;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.AdvisorChain;
import org.springframework.ai.chat.client.advisor.api.BaseAdvisor;
import org.springframework.ai.chat.evaluation.FactCheckingEvaluator;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.document.Document;
import org.springframework.ai.evaluation.EvaluationRequest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.Assert;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/** 同一份发货资料的不同提问方式。模板只绑定一次，不再解析用户输入。 */
final class PromptExamples {
    private static final String FACT = "订单 E-21 由杭州仓在付款后 48 小时内发货。";
    private static final BeanOutputConverter<Delivery> FORMAT = new BeanOutputConverter<>(Delivery.class);
    private final ChatClient chat;
    private final ChatModel model;

    PromptExamples(ChatModel model) {
        this.model = model;
        this.chat = ChatClient.create(model);
    }

    static String prompt(String question) {
        return resource("template", question);
    }

    static String resource(String mode, String question) {
        String file = Map.of("template", "customer-service", "order", "order-analysis",
                "hotel", "hotel-search", "summary", "document-summary").get(mode);
        Assert.notNull(file, "未登记的模板");
        String context = "hotel".equals(mode) ? "甲店 460 元有游泳池，乙店房价未知有游泳池，丙店 600 元。" : FACT;
        return new PromptTemplate(new ClassPathResource("prompts/" + file + ".st"))
                .render(Map.of("context", context, "question", question));
    }

    private boolean supported(String mode, String claim) {
        FactCheckingEvaluator evaluator;
        if ("fact".equals(mode)) {
            evaluator = FactCheckingEvaluator.forBespokeMinicheck(ChatClient.builder(model));
        } else {
            try {
                String template = new ClassPathResource("prompts/fact-checking.st")
                        .getContentAsString(StandardCharsets.UTF_8);
                evaluator = FactCheckingEvaluator.builder(ChatClient.builder(model)).evaluationPrompt(template).build();
            } catch (IOException error) {
                throw new UncheckedIOException("读取核查模板失败", error);
            }
        }
        // Evaluator 从 dataList 读取证据，responseContent 是待核查主张。
        return evaluator.evaluate(new EvaluationRequest("核查订单发货时效", List.of(new Document(FACT)), claim))
                .isPass();
    }

    static Delivery parse(String json) {
        Delivery result = Objects.requireNonNull(FORMAT.convert(json), "没有结构化结果");
        Assert.hasText(result.order, "缺少订单号");
        Assert.isTrue(result.hours > 0 && result.hours <= 168, "超出时效区间");
        return result;
    }

    String run(String mode, String question) {
        String input = prompt(question);
        switch (mode) {
            case "template":
                return model.call(input);
            case "order":
            case "hotel":
            case "summary":
                return model.call(resource(mode, question));
            case "role":
                return chat.prompt(new Prompt(new SystemMessage("你是仓库客服。只使用资料作答。"),
                        new UserMessage(input))).call().content();
            case "few-shot":
                return chat.prompt(new Prompt(List.of(new SystemMessage("按示例提取订单和时效。"),
                        new UserMessage("订单 A-15 于 12 小时内发货。"), new AssistantMessage("A-15|12"),
                        new UserMessage(FACT)))).call().content();
            case "structured":
                String extraction = new PromptTemplate(new ClassPathResource("prompts/structured-extraction.st"))
                        .render(Map.of("context", FACT, "format", FORMAT.getFormat()));
                Delivery delivery = parse(model.call(extraction));
                Assert.isTrue("E-21".equals(delivery.order) && delivery.hours == 48, "结果与订单资料不符");
                return delivery.order + " " + delivery.hours + " 小时";
            case "advisor":
                return chat.prompt(new Prompt(input)).advisors(new GroundingAdvisor()).call().content();
            case "evaluate":
                String plain = model.call(question);
                String grounded = model.call(input);
                return "直接提问 " + plain + "，命中时效=" + hasHours(plain)
                        + "\n带资料 " + grounded + "，命中时效=" + hasHours(grounded);
            case "fact":
            case "judge":
                return "依据核查=" + supported(mode, question);
            default:
                throw new IllegalArgumentException("支持 template / order / hotel / summary / role / few-shot / structured / advisor / evaluate / fact / judge");
        }
    }

    private static boolean hasHours(String text) {
        return Objects.nonNull(text) && text.matches("(?s).*\\b48\\s*小时.*");
    }

    static final class Delivery {
        private String order;
        private int hours;

        public String getOrder() {
            return order;
        }

        public void setOrder(String order) {
            this.order = order;
        }

        public int getHours() {
            return hours;
        }

        public void setHours(int hours) {
            this.hours = hours;
        }
    }

    static final class GroundingAdvisor implements BaseAdvisor {
        @Override
        public ChatClientRequest before(ChatClientRequest request, AdvisorChain chain) {
            return request.mutate().prompt(request.prompt().augmentSystemMessage(
                    "仅依据资料回答，资料不足请回答信息不足。")).build();
        }

        @Override
        public ChatClientResponse after(ChatClientResponse response, AdvisorChain chain) {
            Assert.state(Objects.nonNull(response.chatResponse()), "没有模型响应");
            return response;
        }

        @Override
        public int getOrder() {
            return 10;
        }
    }
}
