package dev.abandoned.aigame.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.mysql.MySQLContainer;

/** JVM 안의 모든 테스트 클래스가 공유하는 MySQL 컨테이너 베이스 (클래스 로드 시 기동, 종료는 Ryuk 이 정리). */
public abstract class MysqlTestBase {

    /** 시험 컨텍스트마다 연결 풀(기본 10개)이 열려 있어, 컨텍스트가 늘면 기본 한도(151)를 넘으므로 한도를 올린다 */
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4").withCommand("--max-connections=600");

    static {
        MYSQL.start();
    }

    /** [1] 컨테이너의 JDBC URL, 계정, 비밀번호를 datasource 프로퍼티로 등록 */
    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", MYSQL::getJdbcUrl);
        r.add("spring.datasource.username", MYSQL::getUsername);
        r.add("spring.datasource.password", MYSQL::getPassword);
    }
}
