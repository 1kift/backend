package io.github.kift.server.api.support;

import io.github.kift.common.jwt.JWTUtil;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test") // 지우면 개발용 kift DB가 비워진다
public class ApiTest {

    protected static final Long USER_ID = 1L; // DataInitializer의 user1

    @Autowired
    private DatabaseCleanup databaseCleanup;

    @Autowired
    private JWTUtil jwtUtil;

    @LocalServerPort
    private int port;

    @BeforeEach
    void setUp() {
        RestAssured.port = port;
        databaseCleanup.execute();
    }

    // user1로 로그인한 요청
    protected RequestSpecification loginRequest() {
        String token = jwtUtil.createAccessToken("user1@gmail.com", "김유저", "사용자1", "USER");

        return RestAssured.given()
                .header("Authorization", "Bearer " + token)
                .contentType(ContentType.JSON);
    }
}
