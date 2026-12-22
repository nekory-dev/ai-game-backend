package dev.abandoned.aigame.config.secrets;

import com.google.api.gax.core.FixedCredentialsProvider;
import com.google.api.gax.rpc.NotFoundException;
import com.google.api.gax.rpc.PermissionDeniedException;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.cloud.secretmanager.v1.SecretManagerServiceClient;
import com.google.cloud.secretmanager.v1.SecretManagerServiceSettings;
import com.google.cloud.secretmanager.v1.SecretVersionName;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Google Secret Manager 읽기 구현. 인증: {@code credentialsFile} 지정 시 서비스 계정 키 파일 (GOOGLE_APPLICATION_CREDENTIALS),
 * 아니면 Application Default Credentials (Cloud Run/GKE/GCE 에 붙은 서비스 계정, 개발 머신은
 * {@code gcloud auth application-default login}).
 * 사용 계정에 대상 시크릿의 {@code roles/secretmanager.secretAccessor} 권한 필요.
 */
public class GcpSecretStore implements SecretStore, AutoCloseable {

    private final SecretManagerServiceClient client;
    private final String projectId;
    private final String version;

    /**
     * [1] Secret Manager 클라이언트 생성
     *
     * @param credentialsFile 키 파일 경로 (비우면 ADC 사용)
     * @throws IllegalStateException 키 파일 없음 또는 클라이언트 생성 실패 시 발생
     */
    public GcpSecretStore(String projectId, String version, String credentialsFile) {
        this.projectId = projectId;
        this.version = version;
        try {
            SecretManagerServiceSettings.Builder settings = SecretManagerServiceSettings.newBuilder();
            Path file = resolveCredentialsFile(credentialsFile);
            if (file != null) {
                try (InputStream in = Files.newInputStream(file)) {
                    GoogleCredentials creds = GoogleCredentials.fromStream(in)
                            .createScoped(List.of("https://www.googleapis.com/auth/cloud-platform"));
                    settings.setCredentialsProvider(FixedCredentialsProvider.create(creds));
                }
            }
            this.client = SecretManagerServiceClient.create(settings.build());
        } catch (IOException e) {
            throw new IllegalStateException(credentialsFile == null || credentialsFile.isBlank()
                    ? "Cannot create the Secret Manager client (are Application Default Credentials available?)"
                    : "Cannot create the Secret Manager client from the credentials file '" + credentialsFile + "': " + e.getMessage(), e);
        }
    }

    /**
     * [2] 키 파일 경로 해석
     *
     * 양끝 따옴표 (.env 표기) 제거, 상대 경로는 작업 디렉터리 기준. 빈 값은 ADC 사용을 뜻하므로 null 반환.
     *
     * @param configured 설정된 경로 문자열
     * @return 절대 경로, 지정이 없으면 null
     * @throws IllegalStateException 파일이 없을 때 발생 (파일 내용은 메시지에 넣지 않음)
     */
    static Path resolveCredentialsFile(String configured) {
        if (configured == null) return null;
        String value = configured.strip();
        // .env 표기의 따옴표 제거 (한쪽만 남은 오타 따옴표도 버림)
        while (!value.isEmpty() && (value.charAt(0) == '"' || value.charAt(0) == '\'')) value = value.substring(1).strip();
        while (!value.isEmpty() && (value.charAt(value.length() - 1) == '"' || value.charAt(value.length() - 1) == '\'')) value = value.substring(0, value.length() - 1).strip();
        if (value.isEmpty()) return null;
        Path path = Path.of(value).toAbsolutePath().normalize();
        if (!Files.isRegularFile(path)) {
            throw new IllegalStateException("The Google credentials file was not found: " + path
                    + " (GOOGLE_APPLICATION_CREDENTIALS / app.secrets.credentials-file; relative paths start from the working directory)");
        }
        return path;
    }

    /**
     * [3] 시크릿 최신 값 조회
     *
     * @return 앞뒤 공백 제거된 값, 시크릿이 없으면 빈 Optional
     * @throws IllegalStateException 접근 권한 없음 시 발생 (권한 부여와 시크릿 존재 여부 확인 안내 포함)
     */
    @Override
    public Optional<String> read(String secretId) {
        try {
            var response = client.accessSecretVersion(SecretVersionName.of(projectId, secretId, version));
            return Optional.of(response.getPayload().getData().toStringUtf8().strip());
        } catch (NotFoundException e) {
            return Optional.empty();
        } catch (PermissionDeniedException e) {
            throw new IllegalStateException("Permission denied reading secret '" + secretId + "' (version " + version + ") in project '"
                    + projectId + "'. Grant roles/secretmanager.secretAccessor on it to the service account that is in use, "
                    + "and check that the secret exists in this project.", e);
        }
    }

    @Override
    public void close() {
        client.close();
    }
}
