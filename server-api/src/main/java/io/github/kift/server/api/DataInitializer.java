package io.github.kift.server.api;

import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// 개발용 계정과 상품. 운영(prod)에서는 만들지 않는다.
// 운영은 테이블을 지우지 않아(ddl-auto: update) 재시작하면 같은 계정을 또 넣다가 실패하고, 알려진 비밀번호의 관리자 계정이 생기기 때문이다.
@Profile("!prod")
@Component
@RequiredArgsConstructor
public class DataInitializer implements ApplicationRunner {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    private final ProductRepository productRepository;

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws Exception {
        UserEntity user1 = UserEntity.create(
                "user1@gmail.com",
                passwordEncoder.encode("asdf1234"),
                "김유저",
                "사용자1",
                "01011112222"
        );
        userRepository.save(user1);

        UserEntity admin1 = UserEntity.createAdmin(
                "admin1@gmail.com",
                passwordEncoder.encode("asdf1234"),
                "김어드민",
                "관리자1",
                "01012345678"
        );
        userRepository.save(admin1);

        ProductEntity p1 =
                ProductEntity.create("A001", "커피 기프티콘", 5000, 10);
        productRepository.save(p1);

        ProductEntity p2 =
                ProductEntity.create("A002", "치킨 기프티콘", 30000, 5);
        productRepository.save(p2);
    }
}
