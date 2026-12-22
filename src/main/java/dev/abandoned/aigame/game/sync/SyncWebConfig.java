package dev.abandoned.aigame.game.sync;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** /api/game 하위 경로에 동기화 인터셉터를 등록하는 설정. */
@Configuration
class SyncWebConfig implements WebMvcConfigurer {
    private final SyncInterceptor interceptor;

    SyncWebConfig(SyncInterceptor interceptor) {
        this.interceptor = interceptor;
    }

    /**
     * [1] 동기화 인터셉터 등록 (/api/game 하위 전체 경로 대상)
     */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(interceptor).addPathPatterns("/api/game/**");
    }
}
