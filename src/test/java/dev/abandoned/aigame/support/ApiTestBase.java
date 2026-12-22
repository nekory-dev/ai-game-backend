package dev.abandoned.aigame.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.ObjectMapper;

/**
 * MockMvc 기반 API 테스트 공용 베이스: 전체 컨텍스트(test 프로필)와 MySQL 컨테이너 사용.
 * 가입, 인증, 로그인 쿠키 부착 헬퍼 제공. 상속해서 사용하고 사용자는 {@code newUser()} 로 만들 것.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class ApiTestBase extends MysqlTestBase {

    @Autowired protected MockMvc mvc;
    @Autowired protected ObjectMapper json;
    @Autowired protected RecordingMailer mailbox;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate baseJdbc;

    /** 로그인된 세션 (cp_token 쿠키와 정규화된 이메일). */
    public record Session(Cookie cookie, String email) {}

    /** [1] 중복 없는 테스트용 이메일(u + UUID 앞 8자 + @example.com) 생성 */
    protected String uniqueEmail() {
        return "u" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    }

    /**
     * [2] 가입, 메일 링크 인증, 로그인까지 실제 사용자 흐름대로 수행
     *
     * @param email 가입 이메일 (비밀번호는 password123 고정)
     * @return 로그인 쿠키를 가진 Session
     */
    protected Session register(String email) throws Exception {
        String normalized = email.trim().toLowerCase();
        signUp(email);
        mvc.perform(get("/api/auth/verify-email").param("token", mailbox.last(normalized).token()))
                .andExpect(status().isFound());
        var res = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"password123\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        return new Session(res.getCookie("cp_token"), normalized);
    }

    /**
     * [3] 가입만 수행 (계정은 미인증 상태 유지, 201 확인)
     *
     * @param email 가입 이메일 (비밀번호는 password123 고정)
     */
    protected ResultActions signUp(String email) throws Exception {
        return mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"password123\"}"))
                .andExpect(status().isCreated());
    }

    /** [4] 새 이메일로 가입, 인증, 로그인을 마친 세션 생성 */
    protected Session newUser() throws Exception {
        return register(uniqueEmail());
    }

    /** [4-1] 관리자 권한 계정으로 가입, 인증, 로그인한 세션 생성 (권한은 로그인 토큰에 담기므로 승격 뒤 다시 로그인) */
    protected Session newDeveloper() throws Exception {
        Session s = newUser();
        baseJdbc.update("update users set role = 'admin' where email = ?", s.email());
        var res = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + s.email() + "\",\"password\":\"password123\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        return new Session(res.getCookie("cp_token"), s.email());
    }

    /** [5] 세션의 쿠키를 붙여 요청 실행 */
    protected ResultActions as(Session s, MockHttpServletRequestBuilder req) throws Exception {
        return mvc.perform(req.cookie(s.cookie()));
    }

    /**
     * [6] 요청에 JSON 본문 설정
     *
     * @param body String 이면 그대로, 그 외 객체는 JSON 으로 직렬화
     */
    protected MockHttpServletRequestBuilder jsonBody(MockHttpServletRequestBuilder req, Object body) throws Exception {
        return req.contentType(MediaType.APPLICATION_JSON).content(body instanceof String s ? s : json.writeValueAsString(body));
    }
}
