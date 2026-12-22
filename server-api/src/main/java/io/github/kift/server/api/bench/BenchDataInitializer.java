package io.github.kift.server.api.bench;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.api.order.redis.RedisStockService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 부하 테스트(bench 프로필)용 데이터: 사용자 N명과 지금 열린 재고 K개 이벤트 하나.
 *
 * <ul>
 *   <li>사용자는 bench1@kift.io ~ benchN@kift.io, 비밀번호는 모두 {@link #PASSWORD}다.
 *       BCrypt는 일부러 느리므로 해시는 한 번만 만들어 모든 사용자에게 같이 쓴다.</li>
 *   <li>이벤트는 openAt = 지금이라 GET /api/v1/events/upcoming이 바로 이 이벤트를 준다 (기존 DataInitializer는 이벤트를 만들지 않는다).</li>
 *   <li>4단계 Redis 재고 방식(redis-stock.enabled=true)이면 커밋 뒤 Redis에 재고를 적재한다.</li>
 *   <li>DataInitializer(user1, admin1, A001, A002)와 이메일, 닉네임, 전화번호, 상품 코드가 겹치지 않는다.</li>
 * </ul>
 */
@Slf4j
@Profile("bench")
@Component
public class BenchDataInitializer implements ApplicationRunner {

    public static final String PASSWORD = "bench1234";
    static final String PRODUCT_CODE = "BENCH01";
    static final int PRICE = 1000;

    private final UserRepository userRepository;
    private final ProductRepository productRepository;
    private final EventRepository eventRepository;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate transactionTemplate;
    private final ObjectProvider<RedisStockService> redisStockService;
    private final int users;
    private final int stock;

    public BenchDataInitializer(UserRepository userRepository,
                                ProductRepository productRepository,
                                EventRepository eventRepository,
                                PasswordEncoder passwordEncoder,
                                TransactionTemplate transactionTemplate,
                                ObjectProvider<RedisStockService> redisStockService,
                                @Value("${kift.bench.users:1000}") int users,
                                @Value("${kift.bench.stock:10}") int stock) {
        this.userRepository = userRepository;
        this.productRepository = productRepository;
        this.eventRepository = eventRepository;
        this.passwordEncoder = passwordEncoder;
        this.transactionTemplate = transactionTemplate;
        this.redisStockService = redisStockService;
        this.users = users;
        this.stock = stock;
    }

    @Override
    public void run(ApplicationArguments args) {
        String eventId = transactionTemplate.execute(status -> {
            saveUsers();
            return saveEvent().getEventId();
        });

        // Redis 적재는 DB 커밋 뒤에 한다 (load가 DB의 남은 재고를 읽는다).
        redisStockService.ifAvailable(service -> service.load(eventId));

        log.info("bench 데이터 준비: 사용자 {}명, 이벤트 {} (재고 {}), Redis 적재 {}",
                users, eventId, stock, redisStockService.getIfAvailable() != null);
    }

    private void saveUsers() {
        String encoded = passwordEncoder.encode(PASSWORD);
        List<UserEntity> list = new ArrayList<>(users);
        for (int i = 1; i <= users; i++) {
            list.add(UserEntity.create(
                    "bench" + i + "@kift.io",
                    encoded,
                    "벤치",
                    "bench" + i,
                    "019" + String.format("%08d", i)
            ));
        }
        userRepository.saveAll(list);
    }

    private EventEntity saveEvent() {
        ProductEntity product = productRepository.save(
                ProductEntity.create(PRODUCT_CODE, "부하 테스트 상품", PRICE, stock));
        LocalDateTime now = LocalDateTime.now();
        return eventRepository.save(
                EventEntity.create(product.getId(), PRICE, stock, now, now.plusHours(1)));
    }
}
