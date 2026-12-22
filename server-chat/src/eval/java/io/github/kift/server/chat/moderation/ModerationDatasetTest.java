package io.github.kift.server.chat.moderation;

import io.github.kift.server.chat.moderation.ai.Label;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ModerationDatasetTest {
    @Test
    void 인용된_채팅의_쉼표와_따옴표와_줄바꿈을_보존한다() throws IOException {
        String csv = "content,expected,note\n\"답은 \"\"네\"\",\n맞죠?\",NONE,\"\"\n";
        var rows = ModerationDataset.loadRows(new ByteArrayResource(csv.getBytes(StandardCharsets.UTF_8)));

        assertThat(rows).containsExactly(new ModerationDataset.Row("답은 \"네\",\n맞죠?", Label.NONE, ""));
    }

    @Test
    void 도메인에_있어도_판별에_쓰지_않는_라벨은_거절한다() {
        for (String label : new String[]{"SPAM", "OTHER"}) {
            String csv = "content,expected,note\n채팅," + label + ",\n";
            var sheet = new ByteArrayResource(csv.getBytes(StandardCharsets.UTF_8));
            assertThatIllegalArgumentException().isThrownBy(() -> ModerationDataset.loadRows(sheet))
                    .withMessageContaining(label);
        }
    }
}
