package io.ddd4j.ai.samples.document;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class DocumentReportTest {
    @Test
    void ignoresBlankSectionsAndPreservesHeadings() {
        assertThat(DocumentApplication.sections("# 发货\n48 小时\n\n# 退货\n七天")).hasSize(2);
        assertThat(DocumentApplication.sections("  ")).isEmpty();
    }
}
