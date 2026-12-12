package io.github.kift.server.chat.moderation;

import io.github.kift.domain.chat.entity.SanctionReason;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 후보 K: 금칙어와 정규식으로 판별한다. 실험의 기준선이다.
 * 같은 입력에는 항상 같은 답을 낸다.
 */
@Component
public class KeywordMessageClassifier implements MessageClassifier {

    // 휴대폰 번호: 010-1234-5678, 01012345678, 010 1234 5678
    // 앞뒤에 숫자가 붙어 있으면(긴 주문번호 등) 번호로 보지 않는다.
    private static final Pattern PHONE =
            Pattern.compile("(?<!\\d)01[016789][-.\\s]?\\d{3,4}[-.\\s]?\\d{4}(?!\\d)");

    private static final List<String> ADVERTISEMENT_WORDS =
            List.of("오픈채팅", "오픈톡", "open.kakao.com", "카톡아이디", "카톡 아이디");

    private static final List<String> ABUSE_WORDS =
            List.of("씨발", "시발", "병신", "개새끼", "꺼져", "닥쳐");

    // 개인정보 → 광고 → 욕설 순서로 보고, 처음 걸린 사유 하나만 돌려준다.
    @Override
    public Optional<SanctionReason> classify(String content) {
        String text = content.toLowerCase(Locale.ROOT);

        if (PHONE.matcher(text).find()) {
            return Optional.of(SanctionReason.PRIVACY);
        }
        if (containsAny(text, ADVERTISEMENT_WORDS)) {
            return Optional.of(SanctionReason.ADVERTISEMENT);
        }
        if (containsAny(text, ABUSE_WORDS)) {
            return Optional.of(SanctionReason.ABUSE);
        }
        return Optional.empty();
    }

    private static boolean containsAny(String text, List<String> words) {
        return words.stream().anyMatch(text::contains);
    }
}
