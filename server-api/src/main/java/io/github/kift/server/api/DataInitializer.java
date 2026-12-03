package io.github.kift.server.api;

import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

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
                ProductEntity.create("A001", "커피 기프티콘", 5000, 1000, 10);
        productRepository.save(p1);

        ProductEntity p2 =
                ProductEntity.create("A002", "치킨 기프티콘", 30000, 1000, 5);
        productRepository.save(p2);
    }
}
