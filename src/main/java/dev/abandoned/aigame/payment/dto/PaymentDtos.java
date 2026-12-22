package dev.abandoned.aigame.payment.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;

/** 결제 API 의 요청과 응답 모양. 결제 키 전체와 비밀 키는 어떤 응답에도 넣지 않는다. */
public final class PaymentDtos {
    private PaymentDtos() {}

    public record ProductView(String code, String name, long priceKrw, long credits, boolean enabled) {}

    /** 상점 화면 설정. limitReached 는 시험 결제 상한에 도달해 더 결제할 수 없는 상태. */
    public record PublicConfig(boolean enabled, String provider, String clientKey, boolean limitReached, List<ProductView> products) {}

    public record OrderView(String orderId, long userId, String productCode, String productName, long amountKrw, long grantedCredits, String status,
                            String provider, String method, String receiptUrl, long createdAt) {}

    public record PaymentResult(String orderId, String status, long creditedCredits, long balance) {}

    public record RefundResult(long refundId, String orderId, long amountKrw, long creditsClawed, String status) {}

    public record CreateOrderRequest(@NotBlank @Size(max = 32) String productCode) {}

    public record ConfirmRequest(@NotBlank @Size(max = 200) String paymentKey, @NotBlank @Size(max = 36) String orderId, @Positive long amount) {}
}
