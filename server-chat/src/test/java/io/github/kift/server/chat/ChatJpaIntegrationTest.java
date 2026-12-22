package io.github.kift.server.chat;

import io.github.kift.domain.chat.entity.ChatEntity;
import io.github.kift.domain.chat.entity.ChatSanctionEntity;
import io.github.kift.domain.chat.entity.SanctionReason;
import io.github.kift.domain.chat.entity.SanctionType;
import io.github.kift.domain.chat.repository.ChatRepository;
import io.github.kift.domain.chat.repository.ChatSanctionRepository;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfEnvironmentVariable(named = "KIFT_TEST_MYSQL_URL", matches = "jdbc:mysql://127\\.0\\.0\\.1:\\d+/kift_v4_test")
@EnabledIfEnvironmentVariable(named = "KIFT_TEST_REDIS_PORT", matches = "\\d+")
@EnabledIfEnvironmentVariable(named = "KIFT_TEST_INSTANCE", matches = "[a-f0-9]{32}")
class ChatJpaIntegrationTest {

    @Autowired UserRepository users;
    @Autowired ChatRepository chats;
    @Autowired ChatSanctionRepository sanctions;
    @Autowired EntityManager entityManager;
    @Autowired StringRedisTemplate redis;
    @Autowired DataSource dataSource;

    @DynamicPropertySource
    static void isolatedServices(DynamicPropertyRegistry registry) {
        registry.add("chat.moderation.enabled", () -> false);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.datasource.jdbc-url", () -> System.getenv("KIFT_TEST_MYSQL_URL"));
        registry.add("spring.datasource.username", () -> "root");
        registry.add("spring.datasource.password", () -> "");
        registry.add("spring.data.redis.port", () -> System.getenv("KIFT_TEST_REDIS_PORT"));
        registry.add("kift.jwt.secret-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
    }

    @Test
    @Transactional
    void 저장된_증거를_기준으로_회원의_제재를_조회하고_시스템_감사를_남긴다() {
        IsolatedChatServices.verifyRedis(redis);
        IsolatedChatServices.verifyMySql(dataSource);
        UserEntity user = users.saveAndFlush(UserEntity.create("jpa-fixture@example.test",
                "fixture", "테스트", "JPA테스트", "01000008941"));
        Long userId = user.getId();
        String chatId = UUID.randomUUID().toString();
        LocalDateTime sentAt = LocalDateTime.of(2026, 12, 4, 12, 0);
        ChatEntity evidence = chats.saveAndFlush(ChatEntity.create(chatId, userId, "증거", user.getNickname(), sentAt));
        sanctions.saveAndFlush(ChatSanctionEntity.create(evidence.getId(), SanctionType.WARNING, SanctionReason.SPAM,
                sentAt.plusSeconds(30)));
        entityManager.clear();

        assertThat(users.findByIdAndDeletedFalse(userId)).isPresent();
        assertThat(chats.findByChatId(chatId)).hasValueSatisfying(chat -> {
            assertThat(chat.getSentAt()).isEqualTo(sentAt);
            assertThat(chat.getCreatedAt()).isNotNull();
            assertThat(chat.getUpdatedAt()).isNotNull();
            assertThat(chat.getCreatedBy()).isZero();
            assertThat(chat.getUpdatedBy()).isZero();
        });
        assertThat(sanctions.findByEvidenceUserId(userId)).singleElement().satisfies(sanction -> {
            assertThat(sanction.getEvidenceId()).isEqualTo(evidence.getId());
            assertThat(sanction.getReason()).isEqualTo(SanctionReason.SPAM);
            assertThat(sanction.getCreatedAt()).isNotNull();
            assertThat(sanction.getCreatedBy()).isZero();
            assertThat(sanction.getUpdatedBy()).isZero();
        });
        assertThat(sanctions.findByEvidenceUserId(-1L)).isEmpty();
    }
}
