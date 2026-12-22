package dev.abandoned.aigame.payment.service;

import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.config.AppProperties;
import dev.abandoned.aigame.credit.service.CreditService;
import dev.abandoned.aigame.payment.dto.PaymentDtos.ProductView;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** 충전 상품 목록 (app.payment.products). 지급 크레딧 = 결제 금액(원) x 크레딧 환산 + 보너스. */
@Component
public class ProductCatalog {

    private final AppProperties.Payment payment;
    private final CreditService credits;

    public ProductCatalog(AppProperties props, CreditService credits) {
        this.payment = props.getPayment();
        this.credits = credits;
    }

    /** [1] 전체 상품 (막아둔 상품 포함) */
    public List<ProductView> all() {
        return payment.getProducts().stream().map(this::view).toList();
    }

    /**
     * [2] 주문 가능한 상품 조회
     *
     * @throws ApiException 없는 상품은 400, 막아둔 상품은 403 PRODUCT_DISABLED
     */
    public ProductView require(String code) {
        AppProperties.Product p = payment.getProducts().stream().filter(x -> x.getCode().equals(code)).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "Unknown product."));
        if (!p.isEnabled()) throw ApiException.of(HttpStatus.FORBIDDEN, "error.product_disabled", "PRODUCT_DISABLED");
        return view(p);
    }

    private ProductView view(AppProperties.Product p) {
        return new ProductView(p.getCode(), p.getName(), p.getPriceKrw(), credits.creditsOfKrw(p.getPriceKrw()) + p.getBonusCredits(), p.isEnabled());
    }
}
