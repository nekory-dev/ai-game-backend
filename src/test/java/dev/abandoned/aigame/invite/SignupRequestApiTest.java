package dev.abandoned.aigame.invite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.invite.entity.SignupRequest;
import dev.abandoned.aigame.invite.repository.InviteCodeRepository;
import dev.abandoned.aigame.invite.repository.SignupRequestRepository;
import dev.abandoned.aigame.invite.service.InviteService;
import dev.abandoned.aigame.support.ApiTestBase;
import dev.abandoned.aigame.support.RecordingInviteMailer;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

/** 가입 신청 접수(공개 API)와 승인, 거절, 메일 발송의 규칙 검증. */
class SignupRequestApiTest extends ApiTestBase {

    @Autowired InviteService invites;
    @Autowired SignupRequestRepository requests;
    @Autowired InviteCodeRepository codes;
    @Autowired RecordingInviteMailer inviteMail;

    @BeforeEach
    void reset() { inviteMail.reset(); }

    private ResultActions request(String email, String note) throws Exception {
        return mvc.perform(jsonBody(post("/api/auth/signup-request"), Map.of("email", email, "note", note)));
    }

    private SignupRequest stored(String email) { return requests.findByEmail(email).orElseThrow(); }

    /** [1] 신청하면 대기 상태로 저장되고 응답은 ok, 메일은 보내지 않음 */
    @Test
    void aRequestIsStoredAsPendingWithoutAnyMail() throws Exception {
        String email = uniqueEmail();
        request(email, "친구 Alex").andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(true));
        var r = stored(email);
        assertThat(r.getStatus()).isEqualTo("pending");
        assertThat(r.getNote()).isEqualTo("친구 Alex");
        assertThat(inviteMail.sentTo(email)).isEmpty();
        assertThat(mailbox.sentTo(email)).as("no verification mail either").isEmpty();
    }

    /** [2] 같은 이메일로 다시 신청해도 한 건이고 메모만 갱신, 이메일은 소문자로 정규화 */
    @Test
    void askingTwiceKeepsOneRequestAndUpdatesTheNote() throws Exception {
        String email = uniqueEmail();
        request(email.toUpperCase(), "첫 메모").andExpect(status().isOk());
        request(email, "둘째 메모").andExpect(status().isOk());
        assertThat(requests.findAll().stream().filter(r -> r.getEmail().equals(email)).count()).isEqualTo(1);
        assertThat(stored(email).getNote()).isEqualTo("둘째 메모");
    }

    /** [3] 이미 가입한 이메일의 신청은 같은 ok 응답이지만 저장하지 않음 */
    @Test
    void anExistingAccountLooksTheSameAndStoresNothing() throws Exception {
        var user = newUser();
        request(user.email(), "").andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(true));
        assertThat(requests.findByEmail(user.email())).isEmpty();
    }

    /** [4] 잘못된 이메일은 400 */
    @Test
    void aMalformedEmailIsRejected() throws Exception {
        request("not-an-email", "").andExpect(status().isBadRequest());
    }

    /** [5] 승인하면 그 이메일에 묶인 1회용 코드가 만들어져 메일로 가고, 그 코드로 가입할 수 있음 */
    @Test
    void approvingIssuesABoundCodeAndMailsIt() throws Exception {
        String email = uniqueEmail();
        request(email, "").andExpect(status().isOk());
        var issued = invites.approve(stored(email).getId(), 1L);

        var mail = inviteMail.sentTo(email);
        assertThat(mail).hasSize(1);
        assertThat(mail.get(0).code()).isEqualTo(issued.code());
        assertThat(mail.get(0).expiresAtMs()).isGreaterThan(System.currentTimeMillis() + 13L * 24 * 3600 * 1000);

        var r = stored(email);
        assertThat(r.getStatus()).isEqualTo("approved");
        assertThat(r.getInviteId()).isEqualTo(issued.id());
        assertThat(r.getDecidedBy()).isEqualTo(1L);
        var code = codes.findById(issued.id()).orElseThrow();
        assertThat(code.getEmail()).isEqualTo(email);
        assertThat(code.getMaxUses()).isEqualTo(1);

        mvc.perform(jsonBody(post("/api/auth/register"), Map.of("email", email, "password", "password123", "inviteCode", issued.code())))
                .andExpect(status().isCreated());
    }

    /** [6] 메일 발송이 실패하면 승인이 취소되고 코드도 남지 않음 */
    @Test
    void aFailedMailUndoesTheApproval() throws Exception {
        String email = uniqueEmail();
        request(email, "").andExpect(status().isOk());
        long id = stored(email).getId();
        long codesBefore = codes.count();
        inviteMail.failNext();
        assertThatThrownBy(() -> invites.approve(id, 1L)).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status().value()).isEqualTo(502));
        assertThat(stored(email).getStatus()).isEqualTo("pending");
        assertThat(stored(email).getInviteId()).isNull();
        assertThat(codes.count()).isEqualTo(codesBefore);
        invites.approve(id, 1L);                                    // 다시 시도하면 성공
        assertThat(stored(email).getStatus()).isEqualTo("approved");
    }

    /** [7] 이미 승인된 신청은 다시 승인할 수 없고 새 신청도 상태를 바꾸지 않음 */
    @Test
    void anApprovedRequestIsFinal() throws Exception {
        String email = uniqueEmail();
        request(email, "").andExpect(status().isOk());
        long id = stored(email).getId();
        invites.approve(id, 1L);
        assertThatThrownBy(() -> invites.approve(id, 1L)).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status().value()).isEqualTo(409));
        assertThatThrownBy(() -> invites.reject(id, 1L)).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status().value()).isEqualTo(409));
        request(email, "다시").andExpect(status().isOk());
        assertThat(stored(email).getStatus()).isEqualTo("approved");
        assertThat(inviteMail.sentTo(email)).hasSize(1);
    }

    /** [8] 거절은 메일 없이 상태만 바꾸고, 같은 이메일이 다시 신청하면 대기로 돌아감 */
    @Test
    void aRejectedRequestCanComeBack() throws Exception {
        String email = uniqueEmail();
        request(email, "").andExpect(status().isOk());
        long id = stored(email).getId();
        invites.reject(id, 7L);
        var rejected = stored(email);
        assertThat(rejected.getStatus()).isEqualTo("rejected");
        assertThat(rejected.getDecidedBy()).isEqualTo(7L);
        assertThat(inviteMail.sentTo(email)).isEmpty();

        request(email, "다시 부탁드립니다").andExpect(status().isOk());
        var again = stored(email);
        assertThat(again.getStatus()).isEqualTo("pending");
        assertThat(again.getNote()).isEqualTo("다시 부탁드립니다");
        assertThat(again.getDecidedBy()).isNull();
    }

    /** [9] 없는 신청은 404 */
    @Test
    void anUnknownRequestIsNotFound() {
        assertThatThrownBy(() -> invites.approve(999_999_999L, 1L)).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status().value()).isEqualTo(404));
        assertThatThrownBy(() -> invites.reject(999_999_999L, 1L)).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status().value()).isEqualTo(404));
    }

    /** [10] 대기 목록은 오래된 순으로 대기 상태만 */
    @Test
    void theQueueListsPendingRequestsOldestFirst() throws Exception {
        String a = uniqueEmail();
        String b = uniqueEmail();
        request(a, "").andExpect(status().isOk());
        Thread.sleep(5);
        request(b, "").andExpect(status().isOk());
        invites.approve(stored(b).getId(), 1L);
        var pending = invites.requests("pending").stream().map(SignupRequest::getEmail).toList();
        assertThat(pending).contains(a).doesNotContain(b);
        assertThat(invites.requests("approved").stream().map(SignupRequest::getEmail)).contains(b);
    }
}
