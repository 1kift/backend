# 배포용 이미지. jar는 미리 만든다: ./gradlew :server-chat:bootJar
# 빌드: docker build -t kift-server-chat server-chat
FROM eclipse-temurin:25-jre

# GHCR 패키지를 이 저장소에 연결한다 (저장소 권한을 따르고, 저장소 화면에 패키지가 보인다)
LABEL org.opencontainers.image.source=https://github.com/1kift/backend

RUN groupadd --system app && useradd --system --gid app app
WORKDIR /app
COPY build/libs/app.jar app.jar
USER app

EXPOSE 8081
# 컨테이너 메모리 한도의 75%까지 힙으로 쓴다
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
