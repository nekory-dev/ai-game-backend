package dev.abandoned.aigame.e2e;

import dev.abandoned.aigame.AiGameApplication;
import dev.abandoned.aigame.support.FakeGeminiGateway;
import java.util.List;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.MapPropertySource;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 대본 모델과 일회용 MySQL 로 백엔드 전체를 띄워 실제 프론트엔드를 브라우저로 구동하는 e2e 서버.
 * 테스트 스위트에 포함되지 않으며 main 으로 수동 실행. 시나리오: Noa는 처음부터 이름 없는 여성으로 등장하고, 3턴에 이름을 밝히며, 턴마다 가까워진다.
 */
public class E2eServer {

    /** 항상 응답하는 대본 모델: 스토리 턴과 그에 이어지는 상태 갱신 응답 생성. */
    static class ScriptedGemini extends FakeGeminiGateway {
        private final java.util.Set<Integer> failedOnce = java.util.concurrent.ConcurrentHashMap.newKeySet();
        private static final java.util.regex.Pattern TURN = java.util.regex.Pattern.compile("\\(턴 (\\d+)\\)");

        /**
         * [1] 요청 종류별 대본 응답 생성
         *
         * 스토리 패스는 턴 번호별 서술(3턴에 Noa 이름 공개), 상태 패스는 요청에 담긴 최신 (턴 N) 기준 JSON 반환.
         * 입력에 FAIL_STATUS 가 있으면 해당 턴의 첫 상태 패스를 잘못된 JSON 으로 응답 (1회 실패 후 재시도 검증용).
         */
        @Override
        public synchronized Response generateContent(String model, ArrayNode contents, ObjectNode config) {
            boolean statusPass = config != null && config.path("responseSchema").path("properties").has("npcs");
            if (!statusPass) {
                int n = (contents.size() - 1) / 2 + 1;           // 완료된 턴마다 히스토리에 메시지 2개
                String story = "복도가 길게 이어진다. 멀리서 정체불명의 여성이 이쪽을 지켜본다. (턴 " + n + ")";
                if (n == 3) story = "그녀가 입을 열었다. \"내 이름은 Noa야. Noa라고 불러.\" 그녀의 티어는 70이라고 했다. (턴 3) [ IDENTITY_REVEALED : NOA_NAME ]";
                if (n > 3) story = "Noa가 곁에 다가와 속삭인다. (턴 " + n + ")";
                return new Response(true, true, List.of(new ResponsePart("Noa의 정체를 아직 밝히지 않는다. 턴 " + n, true), new ResponsePart(story, false)), new Usage(100, 50, 150, 40));
            }
            String request = contents.toString();
            if (request.contains("FAIL_STATUS") && failedOnce.add(request.hashCode())) {
                return new Response(true, true, List.of(new ResponsePart("not json", false)), new Usage(10, 5, 15, 0));
            }
            int n = 1;
            java.util.regex.Matcher m = TURN.matcher(contents.toString());
            while (m.find()) n = Integer.parseInt(m.group(1));       // 이 턴의 스토리가 상태 요청에 포함됨
            int noa = Math.min(n * 60, 400);
            String status = "{\"thinking\":\"상태 분석\",\"tier\":45,\"vitality\":100,\"neuralStability\":85,\"injuries\":\"안정적\",\"threatLevel\":\"낮음\","
                    + "\"survivalChance\":95,\"cyberware\":\"기본\",\"npcs\":[{\"name\":\"Noa\",\"age\":\"20세\",\"gender\":\"여성\",\"tier\":\"70\","
                    + "\"specialty\":\"해커\",\"status\":\"정상\",\"action\":\"지켜본다\"}],"
                    + "\"relationships\":[{\"targetId\":\"noa\",\"targetName\":\"Noa\",\"affinity\":" + noa + "},{\"targetId\":\"rowan\",\"targetName\":\"Rowan\",\"affinity\":120}],"
                    + "\"narrativeLog\":[\"턴 " + n + " 기록\"],\"npcMemory\":[]}";
            return new Response(true, true, List.of(new ResponsePart(status, false)), new Usage(80, 40, 120, 30));
        }
    }

    /** 의도적으로 어노테이션을 달지 않음: @Configuration 을 붙이면 모든 스프링 테스트의 컴포넌트 스캔에 잡힘. */
    static class ScriptedGeminiConfig {
        /** [1] 대본 모델을 @Primary 게이트웨이로 등록 */
        @Bean @Primary
        FakeGeminiGateway scriptedGemini() { return new ScriptedGemini(); }
    }

    /**
     * [1] e2e 서버 기동: MySQL 컨테이너 시작, 설정 고정, 애플리케이션 실행
     *
     * 고정 설정이 .env 보다 우선하며(개발자 DB 접속 방지), 메일은 발송하지 않고 링크를 로그로 출력. 포트는 e2e.port(기본 3011).
     */
    public static void main(String[] args) {
        MySQLContainer mysql = new MySQLContainer("mysql:8.4");
        mysql.start();
        SpringApplication app = new SpringApplication(AiGameApplication.class, ScriptedGeminiConfig.class);
        app.setAdditionalProfiles("test");
        // 최우선 소스로 등록: 개발자 DB 를 가리키는 로컬 .env 가 덮어쓰지 못하게 함
        Map<String, Object> pinned = Map.of(
                "spring.datasource.url", mysql.getJdbcUrl(),
                "spring.datasource.username", mysql.getUsername(),
                "spring.datasource.password", mysql.getPassword(),
                "spring.mail.username", "",                       // 메일 발송 금지, 링크는 로그로 출력
                "spring.mail.password", "",
                "e2e.logging-mailer", "true",
                "app.cors-origins", "http://localhost:3010",      // 테스트 대상 브라우저가 이 포트에서 실행
                "GEMINI_API_KEY", "e2e-dummy-key",              // 타이틀 화면이 키 설정 여부를 확인함 (모델은 대본이라 값은 무관)
                "server.port", System.getProperty("e2e.port", "3011"));
        app.addInitializers(ctx -> ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("e2e-pinned", pinned)));
        app.run(args);
    }
}
