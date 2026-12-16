package io.ddd4j.ai.samples.tools;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ActionsTest {
    @Test
    void readOperationsAreScopedAndApprovalIsSingleUse() {
        Actions actions = new Actions("alice", "east");
        assertThat(actions.order("E-21")).contains("3");
        assertThatThrownBy(() -> actions.order("W-17")).isInstanceOf(IllegalArgumentException.class);
        assertThat(actions.total("19.95", 3)).isEqualTo("59.85");
        assertThatThrownBy(() -> actions.total("-1", 3)).isInstanceOf(IllegalArgumentException.class);
        actions.request("E-21");
        assertThat(actions.applied()).isFalse();
        assertThat(actions.decide("no")).contains("取消");
        assertThat(actions.applied()).isFalse();
        assertThatThrownBy(() -> actions.decide("yes")).isInstanceOf(IllegalStateException.class);
        actions.request("E-21");
        assertThat(actions.decide("yes")).contains("E-21");
        assertThat(actions.applied()).isTrue();
    }
}
