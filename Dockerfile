# 백엔드 이미지: 빌드 단계에서 bootJar 생성, 실행 단계에서 JRE 로 구동 (docker compose 의 backend 서비스가 빌드)
# 빌드 컨텍스트는 저장소 루트. 포트 3001, 기본 프로파일 prod.

# [1] 빌드 단계
FROM eclipse-temurin:25-jdk AS build
WORKDIR /app
# 의존성 레이어 캐시: 소스보다 먼저 복사해 소스만 바뀌면 다운로드 생략
COPY gradlew settings.gradle build.gradle ./
COPY gradle gradle
RUN ./gradlew --no-daemon dependencies > /dev/null 2>&1 || true
COPY src src
# 테스트는 CI 에서 실행하므로 이미지 빌드에서 제외
RUN ./gradlew --no-daemon bootJar -x test

# [2] 실행 단계
FROM eclipse-temurin:25-jre
# 비루트 사용자로 실행 (USER 는 숫자 uid 로 지정)
RUN useradd --system --uid 10001 --create-home app
WORKDIR /app
COPY --from=build /app/build/libs/*.jar app.jar
USER 10001
# 컨테이너 메모리의 75% 까지 힙 사용 (compose 에서 JAVA_OPTS 로 덮어씀)
ENV SPRING_PROFILES_ACTIVE=prod \
    JAVA_OPTS="-XX:MaxRAMPercentage=75"
EXPOSE 3001
# curl 없이 bash 의 /dev/tcp 로 liveness 조회. 부팅 약 2분이므로 compose 가 start-period 를 늘려 덮어씀
HEALTHCHECK --interval=30s --timeout=5s --start-period=40s \
  CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/3001 && printf 'GET /actuator/health/liveness HTTP/1.0\\r\\n\\r\\n' >&3 && grep -q UP <&3"]
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
