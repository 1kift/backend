package io.github.kift.server.chat.moderation;

import io.github.kift.domain.chat.entity.SanctionReason;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface MessageClassifier {
    Optional<SanctionReason> classify(String message);

    /**
     * 채팅 여러 개를 판별한다. 결과의 키는 messages 안의 순서(0부터)다.
     * 답에서 빠진 채팅은 키가 없다. "문제 없음"(빈 Optional)과 구분해야 다시 판별할 수 있다.
     * 기본 구현은 하나씩 부른다. 한 번에 보낼 수 있는 판별기는 이 메서드를 덮어쓴다.
     */
    default Map<Integer, Optional<SanctionReason>> classifyAll(List<String> messages) {
        Map<Integer, Optional<SanctionReason>> verdicts = new HashMap<>();
        for (int i = 0; i < messages.size(); i++) {
            verdicts.put(i, classify(messages.get(i)));
        }
        return verdicts;
    }
}
