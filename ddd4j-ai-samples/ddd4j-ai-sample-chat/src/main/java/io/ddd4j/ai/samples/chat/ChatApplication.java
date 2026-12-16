package io.ddd4j.ai.samples.chat;

import java.util.Arrays;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

@SpringBootApplication(proxyBeanMethods = false)
class ChatApplication {

    public static void main(String[] args) {
        try (ConfigurableApplicationContext context = SpringApplication.run(ChatApplication.class)) {
            ChatSample sample = context.getBean(ChatSample.class);
            String question = args.length == 0 ? "用一句话解释什么是向量检索。" : String.join(" ", args);
            if (args.length >= 2 && "stream".equals(args[0])) {
                sample.askStream(String.join(" ", Arrays.copyOfRange(args, 1, args.length)))
                        .doOnNext(System.out::print).blockLast();
                System.out.println();
            } else if (args.length >= 3 && "session".equals(args[0])) {
                for (int i = 2; i < args.length; i++) {
                    System.out.println(sample.askInSession(args[i], args[1]));
                }
            } else {
                System.out.println(sample.ask(question));
            }
        }
    }
}
