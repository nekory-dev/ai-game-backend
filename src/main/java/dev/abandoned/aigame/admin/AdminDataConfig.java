package dev.abandoned.aigame.admin;

import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/**
 * 관리자 조회 전용 JDBC 연결. 지금은 서비스와 같은 데이터소스를 쓰지만 {@link AdminQueryService} 는 SELECT 만 실행한다.
 * 읽기 전용 DB 계정(cp_reader)으로 바꾸려면 이 빈이 가리키는 DataSource 만 교체하면 된다 (배포 단계에서 시크릿과 함께 적용).
 */
@Configuration
class AdminDataConfig {

    /** [1] 관리자 조회용 템플릿 등록 (이름으로 구분해서 주입) */
    @Bean("adminReadJdbc")
    NamedParameterJdbcTemplate adminReadJdbc(DataSource dataSource) {
        return new NamedParameterJdbcTemplate(dataSource);
    }
}
