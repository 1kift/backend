package io.github.kift.server.api.order.concurrency.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.mysql.MySQLContainer;

/**
 * 실제 MySQL(InnoDB) 위에서 동시성 테스트를 돌리기 위한 베이스 클래스.
 * H2는 락 동작이 MySQL과 달라서 쓰지 않는다.
 *
 * <p>컨테이너는 static으로 한 번만 띄워 모든 하위 테스트 클래스가 공유한다 (JVM 종료 시 Ryuk가 정리).
 * JpaConfig가 spring.datasource.jdbc-url을 직접 바인딩하는 커스텀 DataSource라서
 * @ServiceConnection 대신 @DynamicPropertySource로 접속 정보를 덮어쓴다.
 */
@SpringBootTest
public abstract class MySqlContainerTestSupport {

    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.0")
            .withDatabaseName("kift");

    static {
        MYSQL.start();
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.jdbc-url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);    }
}
