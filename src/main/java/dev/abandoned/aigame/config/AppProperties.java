package dev.abandoned.aigame.config;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** app.* 설정의 타입 바인딩 (환경 변수 기반, application.yml 참고). */
@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private List<String> corsOrigins = List.of("http://localhost:3000");
    /** 일반 로그인 세션은 더 이상 JWT 를 쓰지 않는다 (서버 세션). 시크릿 관리 방식 변경 전까지 설정 항목만 유지. */
    private String jwtSecret = "";
    private boolean secureCookie = false;
    /** 브라우저가 접근하는 앱 주소 (/api 를 프록시하는 프론트엔드). 인증 메일 링크가 이 주소를 가리킴. */
    private String publicUrl = "http://localhost:3000";
    private final RateLimit rateLimit = new RateLimit();
    private final Secrets secrets = new Secrets();
    private final Rag rag = new Rag();
    private final Memory memory = new Memory();
    private final Budget budget = new Budget();
    private final Invite invite = new Invite();
    private final Admin admin = new Admin();
    private final Credit credit = new Credit();
    private final Payment payment = new Payment();
    private final Terms terms = new Terms();
    private final UserKey userKey = new UserKey();
    private final Quill quill = new Quill();
    private final Session session = new Session();

    public Budget getBudget() { return budget; }
    public Invite getInvite() { return invite; }
    public Admin getAdmin() { return admin; }
    public Credit getCredit() { return credit; }
    public Payment getPayment() { return payment; }
    public Terms getTerms() { return terms; }
    public UserKey getUserKey() { return userKey; }
    public Quill getQuill() { return quill; }
    public Session getSession() { return session; }

    public List<String> getCorsOrigins() { return corsOrigins; }
    /** [1] CORS 허용 origin 설정 (각 값 앞뒤 공백 제거, 빈 값 제외) */
    public void setCorsOrigins(List<String> corsOrigins) {
        this.corsOrigins = corsOrigins.stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
    public String getJwtSecret() { return jwtSecret; }
    public void setJwtSecret(String jwtSecret) { this.jwtSecret = jwtSecret; }
    public boolean isSecureCookie() { return secureCookie; }
    public void setSecureCookie(boolean secureCookie) { this.secureCookie = secureCookie; }
    public String getPublicUrl() { return publicUrl; }
    public void setPublicUrl(String publicUrl) { this.publicUrl = publicUrl; }
    public RateLimit getRateLimit() { return rateLimit; }
    public Secrets getSecrets() { return secrets; }
    public Rag getRag() { return rag; }
    public Memory getMemory() { return memory; }

    /**
     * 장기 기억(RAG) 검색 설정. 점수는 코사인 유사도. 검색마다 상위 점수를 로그로 남기므로
     * ("RAG search ... topScores=[...]") 실제 플레이 기준으로 튜닝.
     */
    /** 압축 기억 총량 제어. 압축 기억이 maxCompressed 건을 넘으면 가장 오래된 2건을 mergedChars 자 이내 1건으로 병합. */
    public static class Memory {
        private int maxCompressed = 4;
        private int mergedChars = 800;
        public int getMaxCompressed() { return maxCompressed; }
        public void setMaxCompressed(int v) { this.maxCompressed = v; }
        public int getMergedChars() { return mergedChars; }
        public void setMergedChars(int v) { this.mergedChars = v; }
    }

    public static class Rag {
        private int limit = 3;                  // 턴마다 주입하는 기억 최대 개수
        private double minScore = 0.6;          // 이 점수 미만은 관련 없는 기억으로 제외
        private double scoreMargin = 0.07;      // 최고 점수보다 이만큼 낮은 기억은 제외 (최근 기록에 있는 턴은 최고 점수 계산에서 먼저 뺌)
        public int getLimit() { return limit; }
        public void setLimit(int v) { this.limit = v; }
        public double getMinScore() { return minScore; }
        public void setMinScore(double v) { this.minScore = v; }
        public double getScoreMargin() { return scoreMargin; }
        public void setScoreMargin(double v) { this.scoreMargin = v; }
    }

    /** 로그인 세션 정책 (서버 저장 세션). 절대 만료 안에서 유휴 만료까지 쓰지 않으면 끊긴다. */
    public static class Session {
        private int idleDays = 14;
        private int absoluteDays = 30;
        private int maxPerUser = 10;

        public int getIdleDays() { return idleDays; }
        public void setIdleDays(int v) { this.idleDays = Math.max(1, v); }
        public int getAbsoluteDays() { return absoluteDays; }
        public void setAbsoluteDays(int v) { this.absoluteDays = Math.max(1, v); }
        public int getMaxPerUser() { return maxPerUser; }
        public void setMaxPerUser(int v) { this.maxPerUser = Math.max(1, v); }
    }

    /**
     * 관리자 API 설정. host 와 jwtSecret 이 모두 있어야 켜진다 (하나라도 비면 /api/admin/** 는 모두 404).
     * 관리자 세션은 일반 사용자 세션과 다른 비밀로 서명한다.
     */
    public static class Admin {
        private String host = "";            // 관리자 화면 주소 (예: admin.example.com). 이 호스트로 온 요청만 허용
        private String jwtSecret = "";       // 관리자 세션 서명 비밀 (jwtSecret 과 다른 값)
        private int sessionMinutes = 30;

        public String getHost() { return host; }
        public void setHost(String v) { this.host = v == null ? "" : v.trim(); }
        public String getJwtSecret() { return jwtSecret; }
        public void setJwtSecret(String v) { this.jwtSecret = v == null ? "" : v; }
        public int getSessionMinutes() { return sessionMinutes; }
        public void setSessionMinutes(int v) { this.sessionMinutes = v; }
    }


    /**
     * 크레딧(크레딧) 설정. enabled 가 true 이면 사용자별 일일 한도 대신 크레딧 잔액으로 모델 호출을 허용하고, 호출 비용만큼 차감한다.
     * role=admin 계정은 크레딧이 차감되지만 잔액이 0 이하여도 막지 않는다 (음수 허용). 관리자 비용은 서비스 전체 월 한도(budget.monthlyTotalKrw) 합계에서 제외.
     */
    public static class Credit {
        private boolean enabled = false;
        private long creditsPerKrw = 10;            // 1원 = 10 크레딧 (충전, 비용 환산 모두 같은 비율)
        private double usageMarkup = 1.0;          // 추정 비용 대비 차감 배수 (1.0 = 소모한 만큼)
        private long monthlyFreeCredits = 3000;     // 매달 수령할 수 있는 무료 크레딧 (300원 상당)
        private int freeMaxAccumulatedMonths = 3;  // 수령하지 않아도 쌓이는 무료분의 최대 개월 수 (이번 달 포함)

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { this.enabled = v; }
        public long getCreditsPerKrw() { return creditsPerKrw; }
        public void setCreditsPerKrw(long v) { this.creditsPerKrw = v; }
        public double getUsageMarkup() { return usageMarkup; }
        public void setUsageMarkup(double v) { this.usageMarkup = v; }
        public long getMonthlyFreeCredits() { return monthlyFreeCredits; }
        public void setMonthlyFreeCredits(long v) { this.monthlyFreeCredits = v; }
        public int getFreeMaxAccumulatedMonths() { return freeMaxAccumulatedMonths; }
        public void setFreeMaxAccumulatedMonths(int v) { this.freeMaxAccumulatedMonths = v; }
    }

    /** 결제 설정. provider=fake 는 로컬과 테스트 전용 (prod 에서 payment.enabled 와 함께 쓰면 기동 거부). */
    public static class Payment {
        private boolean enabled = false;
        private String provider = "fake";
        private String clientKey = "";             // 결제창에 쓰는 공개 키
        private String secretKey = "";             // 서버 전용 비밀 키 (Secret Manager 에서 주입)
        private int fakeMaxPayments = 100;          // 가짜 결제사로 승인할 수 있는 전체 결제 횟수 (서비스 전체 합계, 시험 비용 상한)
        private long fakeMaxTotalKrw = 100;         // 가짜 결제사로 승인할 수 있는 전체 금액 합계 (원). 횟수 상한과 함께 적용
        // 10 크레딧(1원)부터 1,000,000 크레딧(100,000원)까지 구현해 두되, 시험 기간에는 최소 상품만 켠다 (나머지는 enabled=false)
        private List<Product> products = List.of(
                product("charge-1", "10 크레딧", 1, true),
                product("charge-10", "100 크레딧", 10, false),
                product("charge-100", "1,000 크레딧", 100, false),
                product("charge-1000", "10,000 크레딧", 1000, false),
                product("charge-10000", "100,000 크레딧", 10000, false),
                product("charge-100000", "1,000,000 크레딧", 100000, false));

        private static Product product(String code, String name, long priceKrw, boolean enabled) {
            Product p = new Product();
            p.setCode(code);
            p.setName(name);
            p.setPriceKrw(priceKrw);
            p.setEnabled(enabled);
            return p;
        }

        public long getFakeMaxTotalKrw() { return fakeMaxTotalKrw; }
        public void setFakeMaxTotalKrw(long v) { this.fakeMaxTotalKrw = v; }
        public int getFakeMaxPayments() { return fakeMaxPayments; }
        public void setFakeMaxPayments(int v) { this.fakeMaxPayments = v; }
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { this.enabled = v; }
        public String getProvider() { return provider; }
        public void setProvider(String v) { this.provider = v == null ? "fake" : v.trim(); }
        public String getClientKey() { return clientKey; }
        public void setClientKey(String v) { this.clientKey = v == null ? "" : v; }
        public String getSecretKey() { return secretKey; }
        public void setSecretKey(String v) { this.secretKey = v == null ? "" : v; }
        public List<Product> getProducts() { return products; }
        public void setProducts(List<Product> v) { this.products = v; }
    }

    /** 충전 상품. 지급 크레딧 = 결제 금액(원) x credit.creditsPerKrw + bonusCredits. */
    public static class Product {
        private String code = "";
        private String name = "";
        private long priceKrw;
        private long bonusCredits;
        private boolean enabled = true;        // false 이면 상점 버튼을 막고 서버도 주문을 거절

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { this.enabled = v; }
        public String getCode() { return code; }
        public void setCode(String v) { this.code = v; }
        public String getName() { return name; }
        public void setName(String v) { this.name = v; }
        public long getPriceKrw() { return priceKrw; }
        public void setPriceKrw(long v) { this.priceKrw = v; }
        public long getBonusCredits() { return bonusCredits; }
        public void setBonusCredits(long v) { this.bonusCredits = v; }
    }

    /**
     * 사용자 API 키 설정. enabled 가 true 이면 크레딧 소진 시 이용자가 등록한 Gemini 키로 호출한다 (키는 AES-256-GCM 으로 암호화해 저장).
     * encryptionKey 는 base64 로 인코딩한 32바이트 마스터 키 (Secret Manager 에서 주입).
     */
    /** Quill 구출 이벤트 (Noa의 부탁, 선택 입력, 호감도 제한). 끄면 모든 관련 동작이 멈추고 기존 동작과 같다. */
    public static class Quill {
        private boolean enabled = true;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { this.enabled = v; }
    }

    public static class UserKey {
        private boolean enabled = false;
        private String encryptionKey = "";
        private int keyVersion = 1;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { this.enabled = v; }
        public String getEncryptionKey() { return encryptionKey; }
        public void setEncryptionKey(String v) { this.encryptionKey = v == null ? "" : v.trim(); }
        /** 저장 행에 기록하는 마스터 키 버전. 키를 교체할 때만 올린다 (교체 절차는 comm 문서 참고). */
        public int getKeyVersion() { return keyVersion; }
        public void setKeyVersion(int v) { this.keyVersion = v; }
    }

    /** 약관 설정. required 가 true 이면 가입 요청에 현재 약관 버전(termsVersion)이 있어야 하고, 동의 기록을 남긴다. 약관 본문은 legal/terms.md. */
    public static class Terms {
        private boolean required = true;
        private String version = "2026-10-26-draft";

        public boolean isRequired() { return required; }
        public void setRequired(boolean v) { this.required = v; }
        public String getVersion() { return version; }
        public void setVersion(String v) { this.version = v == null ? "" : v.trim(); }
    }

    /** 초대 코드 설정. required 가 true 이면 코드 없이는 가입할 수 없다. */
    public static class Invite {
        private boolean required = false;
        private int codeTtlDays = 14;          // 신청 승인으로 발급하는 코드의 유효 기간

        public boolean isRequired() { return required; }
        public void setRequired(boolean v) { this.required = v; }
        public int getCodeTtlDays() { return codeTtlDays; }
        public void setCodeTtlDays(int v) { this.codeTtlDays = v; }
    }

    /**
     * 모델 호출 비용 한도. 금액은 추정 비용(원)이며 단가표와 환율로 환산한다 (실제 청구액과 다를 수 있음).
     * role=admin 계정은 한도 검사와 월 합계에서 모두 제외.
     */
    public static class Budget {
        private boolean enabled = true;
        private long dailyUserKrw = 300;           // 사용자 1명의 하루(한국 시간 0시 기준) 한도
        private long monthlyTotalKrw = 50000;      // 서비스 전체의 월 한도 (한국 시간 매월 1일 0시 기준)
        private double usdKrwRate = 1380;          // 원화 환산 환율
        private double embeddingCharsPerToken = 1.5;   // 임베딩 API 는 토큰 수를 주지 않아 글자 수로 추정 (한글 기준, 값이 작을수록 비용을 크게 추정)
        private List<ModelPrice> models = List.of();

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { this.enabled = v; }
        public long getDailyUserKrw() { return dailyUserKrw; }
        public void setDailyUserKrw(long v) { this.dailyUserKrw = v; }
        public long getMonthlyTotalKrw() { return monthlyTotalKrw; }
        public void setMonthlyTotalKrw(long v) { this.monthlyTotalKrw = v; }
        public double getEmbeddingCharsPerToken() { return embeddingCharsPerToken; }
        public void setEmbeddingCharsPerToken(double v) { this.embeddingCharsPerToken = v > 0 ? v : 1.5; }
        public double getUsdKrwRate() { return usdKrwRate; }
        public void setUsdKrwRate(double v) { this.usdKrwRate = v; }
        public List<ModelPrice> getModels() { return models; }
        public void setModels(List<ModelPrice> v) { this.models = v; }
    }

    /** 모델별 단가 (100만 토큰당 USD). 목록에 없는 모델은 목록 중 가장 비싼 단가로 계산한다. */
    public static class ModelPrice {
        private String name = "";
        private double input;
        private double output;
        private double cache;

        public String getName() { return name; }
        public void setName(String v) { this.name = v; }
        public double getInput() { return input; }
        public void setInput(double v) { this.input = v; }
        public double getOutput() { return output; }
        public void setOutput(double v) { this.output = v; }
        public double getCache() { return cache; }
        public void setCache(double v) { this.cache = v; }
    }

    /** 요청 제한 설정 (인증 15분당, AI 호출 분당). */
    public static class RateLimit {
        private int authPer15Min = 30;
        private int aiPerMin = 30;
        private int userKeyPerMin = 5;
        public int getAuthPer15Min() { return authPer15Min; }
        public void setAuthPer15Min(int v) { this.authPer15Min = v; }
        public int getAiPerMin() { return aiPerMin; }
        public void setAiPerMin(int v) { this.aiPerMin = v; }
        /** 사용자 API 키 등록, 조회, 삭제 요청 분당 한도 (등록은 구글 호출로 키를 검증하므로 낮게 둔다). */
        public int getUserKeyPerMin() { return userKeyPerMin; }
        public void setUserKeyPerMin(int v) { this.userKeyPerMin = v; }
    }

    /**
     * 비밀 값 출처 설정. {@code env}: 환경 변수 (기본, 로컬 개발용). {@code gcp}: Google Secret Manager.
     * 비밀 id 를 비워 두면 해당 값은 계속 환경 변수에서 읽음.
     */
    public static class Secrets {
        private String provider = "env";
        private String projectId = "";
        private String version = "latest";
        private String credentialsFile = "";
        private int refreshSeconds = 300;
        private String geminiApiKeyId = "gemini-api-key";
        private String jwtSecretId = "jwt-secret";
        private String databasePasswordId = "database-password";
        private String mailPasswordId = "";
        private String adminJwtSecretId = "";
        private String paymentSecretKeyId = "";
        private String userKeyEncryptionKeyId = "";

        public boolean isGcp() { return "gcp".equalsIgnoreCase(provider); }

        public String getProvider() { return provider; }
        public void setProvider(String provider) { this.provider = provider; }
        public String getProjectId() { return projectId; }
        public void setProjectId(String projectId) { this.projectId = projectId; }
        /** 서비스 계정 키 파일 경로. 비우면 Application Default Credentials (VM 에 붙은 서비스 계정, gcloud 로그인) 사용. */
        public String getCredentialsFile() { return credentialsFile; }
        public void setCredentialsFile(String credentialsFile) { this.credentialsFile = credentialsFile; }
        public String getVersion() { return version; }
        public void setVersion(String version) { this.version = version; }
        public int getRefreshSeconds() { return refreshSeconds; }
        public void setRefreshSeconds(int refreshSeconds) { this.refreshSeconds = refreshSeconds; }
        public String getGeminiApiKeyId() { return geminiApiKeyId; }
        public void setGeminiApiKeyId(String id) { this.geminiApiKeyId = id; }
        public String getJwtSecretId() { return jwtSecretId; }
        public void setJwtSecretId(String id) { this.jwtSecretId = id; }
        public String getDatabasePasswordId() { return databasePasswordId; }
        public void setDatabasePasswordId(String id) { this.databasePasswordId = id; }
        /** Gmail 앱 비밀번호의 비밀 id. 비우면(기본) 환경 변수 MAIL_PASSWORD 사용. */
        public String getMailPasswordId() { return mailPasswordId; }
        public void setMailPasswordId(String id) { this.mailPasswordId = id; }
        /** 관리자 세션 서명 비밀의 비밀 id. 비우면(기본) 환경 변수 APP_ADMIN_JWT_SECRET 사용. 시크릿을 만들기 전에 배포해도 기동이 실패하지 않도록 기본값은 비어 있다. */
        public String getAdminJwtSecretId() { return adminJwtSecretId; }
        public void setAdminJwtSecretId(String id) { this.adminJwtSecretId = id; }
        /** 결제사 비밀 키의 비밀 id. 비우면(기본) 환경 변수 APP_PAYMENT_SECRET_KEY 사용. */
        public String getPaymentSecretKeyId() { return paymentSecretKeyId; }
        public void setPaymentSecretKeyId(String id) { this.paymentSecretKeyId = id; }
        /** 사용자 API 키 암호화 마스터 키의 비밀 id. 비우면(기본) 환경 변수 USER_KEY_ENCRYPTION_KEY 사용. 시크릿을 만들기 전에 배포해도 기동이 실패하지 않도록 기본값은 비어 있다. */
        public String getUserKeyEncryptionKeyId() { return userKeyEncryptionKeyId; }
        public void setUserKeyEncryptionKeyId(String id) { this.userKeyEncryptionKeyId = id; }
    }
}
