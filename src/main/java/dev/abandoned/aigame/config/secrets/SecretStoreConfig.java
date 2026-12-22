package dev.abandoned.aigame.config.secrets;

import dev.abandoned.aigame.config.AppProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** app.secrets.provider=gcp 일 때만 GcpSecretStore 빈 등록 (종료 시 close 호출). */
@Configuration
@ConditionalOnProperty(name = "app.secrets.provider", havingValue = "gcp")
class SecretStoreConfig {

    @Bean(destroyMethod = "close")
    GcpSecretStore secretStore(AppProperties props) {
        return new GcpSecretStore(props.getSecrets().getProjectId(), props.getSecrets().getVersion(), props.getSecrets().getCredentialsFile());
    }
}
