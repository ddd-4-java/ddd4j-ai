package io.ddd4j.ai.samples.tools;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** 运行仅允许本机用户确认的订单工具示例。 */
@SpringBootApplication(proxyBeanMethods = false)
public class ToolsApplication {

    ToolsApplication() {
    }

    /**
     * 运行仅允许本机用户确认的订单工具示例。
     * @param args 可选的工具调用请求
     * @throws Exception 工具调用或输入读取失败
     */
    public static void main(String[] args) throws Exception {
        try (ConfigurableApplicationContext context = SpringApplication.run(ToolsApplication.class)) {
            Actions actions = new Actions("alice", "east");
            String question = args.length == 0 ? "先调用 order 查 E-21，再用 total 计算应付总额。"
                    : String.join(" ", args);
            ChatClient client = ChatClient.create(context.getBean(ChatModel.class));
            String answer = client.prompt(new Prompt(new SystemMessage("必须查询工具并依据结果回答。取消订单仅可提申请。"),
                    new UserMessage(question))).tools(actions).call().content();
            if (actions.waiting()) {
                System.out.println("确认取消本次会话的订单 E-21？输入 yes 确认，其余取消。");
                BufferedReader console = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
                System.out.println(actions.decide(console.readLine()));
            } else {
                System.out.println(answer);
            }
        }
    }
}
