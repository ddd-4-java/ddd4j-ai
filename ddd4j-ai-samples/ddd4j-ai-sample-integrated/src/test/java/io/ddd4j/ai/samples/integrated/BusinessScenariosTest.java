package io.ddd4j.ai.samples.integrated;

import io.ddd4j.ai.extension.agent.service.AgentService;
import io.ddd4j.ai.extension.asr.service.AsrService;
import io.ddd4j.ai.extension.asr.service.AudioFormat;
import io.ddd4j.ai.extension.tts.service.TtsService;
import io.ddd4j.ai.extension.ocr.service.Invoice;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.time.LocalDateTime;
import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BusinessScenariosTest {
    @Test
    void rejectsIncompleteOrFailedSseAndUnapprovedTools() {
        String answer = "data:{\"type\":\"answer\",\"value\":\"ok\"}\n";
        String done = "data:{\"type\":\"done\"}\n";
        String output = "data:{\"type\":\"output\",\"name\":\"search_hotels\",\"value\":\"[]\"}\n";
        String success = "data:{\"type\":\"tool\",\"name\":\"search_hotels\",\"value\":\"SUCCESS\"}\n";
        assertThat(AgentConversation.result(output + success + answer + done, "search_hotels")).contains("ok");
        assertThatThrownBy(() -> AgentConversation.result(output + answer, "search_hotels"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> AgentConversation.result(answer + done, "search_hotels"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> AgentConversation.result(output + "data:{\"type\":\"error\"}\n" + answer + done,
                "search_hotels")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void doesNotUseAgentOrSpeechIfNoTranscript() throws Exception {
        AsrService asr = mock(AsrService.class);
        AgentService agent = mock(AgentService.class);
        TtsService tts = mock(TtsService.class);
        File file = new File("silence.wav");
        when(asr.transcribe(file, AudioFormat.wav44100Stereo16())).thenReturn(" ");
        assertThatThrownBy(() -> BusinessScenarios.voice(file, asr, agent, tts, "voice", null))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(agent, tts);
    }

    @Test
    void aggregatesExactAmountsAndRejectsDuplicates() {
        Invoice invoice = mock(Invoice.class);
        when(invoice.getInvoiceNumber()).thenReturn("INV001");
        when(invoice.getAmount()).thenReturn(new BigDecimal("12.30"));
        assertThat(BusinessScenarios.sum(List.of(invoice))).isEqualByComparingTo("12.30");
        assertThatThrownBy(() -> BusinessScenarios.sum(List.of(invoice, invoice)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void doesNotSwitchToExternalServiceByMistake() {
        assertThat(BusinessScenarios.localOutput("say", "reply.aiff")).isTrue();
        assertThat(BusinessScenarios.localOutput("edge", "reply.mp3")).isFalse();
        assertThatThrownBy(() -> BusinessScenarios.localOutput("typo", "reply.mp3"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BusinessScenarios.localOutput("say", "reply.mp3"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void schedulesNextReportOnceInLocalTime() {
        LocalDateTime first = LocalDateTime.parse("2026-12-16T10:30:00");
        assertThat(BusinessScenarios.nextRun("10:31", first)).isEqualTo(first.plusMinutes(1));
        assertThat(BusinessScenarios.nextRun("10:29", first)).isEqualTo(first.plusDays(1).minusMinutes(1));
        assertThatThrownBy(() -> BusinessScenarios.nextRun("25:61", first))
                .isInstanceOf(java.time.DateTimeException.class);
    }
}
