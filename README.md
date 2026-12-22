# ai-game-backend

[English](#english) | [한국어](#한국어) | [日本語](README.ja.md)

## English

A portfolio excerpt of the backend for a text-based narrative game driven by an LLM (Google Gemini).
It is **a curated excerpt of a private production codebase**. All character names, story texts, prompts
and game data in this repository are **fictional placeholders** written for demonstration; the real
narrative content and prompt engineering are intentionally not included. The code, schema and tests are real.

Stack: Java 25, Spring Boot 4, Spring Data JPA, Flyway, MySQL 8, Testcontainers, Google GenAI SDK, JWT (admin).
Companion repository: [`ai-game-frontend`](https://github.com/nekory-dev/ai-game-frontend) (React 19 + TypeScript + Vite).

### What this repository demonstrates

| Topic | Where to look |
|---|---|
| **Server-authoritative UI text.** The client ships no story or UI wording; every string is served by key, and *gated* bundles are delivered only to accounts that earned them. | `ui/UiTextService`, `resources/i18n/*/gated-*.json` |
| **Information-leak prevention.** A gate model decides what each account may see; responses are masked and opaque ids replace hidden characters. A test-side `LeakScanner` fails the build if any hidden value appears in any response. | `view/` (`GateRules`, `ClientViewAssembler`, `TextRedactor`, `OpaqueIds`), `view/LeakScanner` |
| **AI-only settings.** A per-character *secret note* is injected into the prompt but is never part of any user-facing payload; a developer-only API shows it for debugging. | `game/markdown/GameCharacters`, `game/session/service/DevCharacterService`, `SecretNoteApiTest` |
| **LLM gateway.** Two-pass turns (story, then state), retry policy, context caching, failure classification, prompt capture for a developer view. | `gemini/` |
| **Cost control.** Pricing tables, per-user budget guard, usage ledger, user-supplied API keys stored with AES-GCM. | `budget/`, `userkey/` |
| **Credits and payments.** Idempotent credit ledger, payment orders/refunds with a pluggable gateway (fake implementation included), reconcile job, amount and count limits. | `credit/`, `payment/` |
| **Accounts and safety.** Email verification, invite gate, session cookies, rate limiting, admin API on a separate host with audit log. | `auth/`, `invite/`, `security/`, `admin/` |
| **Game sessions.** Turn pipeline, memory compression, vector memory, save slots, a single-instance session guard. | `game/session/`, `vectors/`, `saves/` |
| **Data-driven content.** Characters are plain Markdown files validated at startup; i18n (ko/en/ja) with drift detection in the full project. | `game/markdown/`, `resources/game`, `resources/i18n` |

### Languages

UI texts, game data and prompts exist in Korean, English and Japanese (`resources/i18n`, `resources/game`, `resources/prompts`). Korean is the source of truth and the default; the others are opened with an environment variable and fall back to Korean for anything missing:

```bash
APP_ENABLED_LANGUAGES=ko,en,ja ./gradlew bootRun
```

`LanguageDriftTest` records a hash of the Korean source next to every translated file (`_sources.json`) and fails when a source changes without its translation being reviewed (`DRIFT_REWRITE=1` refreshes the record). `MultiLanguageSampleTest` and `LanguageEnabledSampleApiTest` check identifiers, keys and placeholders across languages.

### Run

```bash
# MySQL for local development
docker compose -f docker-compose.dev.yml up -d
# Tests need Docker (Testcontainers starts MySQL)
./gradlew test
```

Secrets are never read from the repository. In production they come from a secret manager; locally use environment variables.

### License

All rights reserved. Published for viewing only, see `LICENSE`.

## 한국어

LLM(Google Gemini)이 서사를 만드는 텍스트 게임 백엔드의 **포트폴리오용 발췌본**입니다. 비공개 운영 코드에서 구조를 보여 주는 부분만 골랐고,
이 저장소의 **인물 이름, 이야기 문구, 프롬프트, 게임 데이터는 모두 시연용 가상 샘플**입니다. 실제 서사 내용과 프롬프트는 포함하지 않았습니다.
코드, 스키마, 시험은 실제 코드입니다.

기술: Java 25, Spring Boot 4, JPA, Flyway, MySQL 8, Testcontainers, Google GenAI SDK. 짝이 되는 저장소: `ai-game-frontend`.

핵심 설계: 서버가 화면의 모든 글자를 내려주는 구조(조건을 달성한 계정에게만 별도 묶음 전달), 정보 노출 차단 모델과 노출 검사 시험,
AI 전용 비밀 설정 칸, 두 단계 턴 처리와 LLM 호출 게이트웨이, 비용 한도와 크레딧 원장, 결제 흐름, 인증과 관리자 보호, 저장과 기억 압축.
위 표의 위치를 따라가며 읽으면 됩니다.

다국어: 화면 문구, 게임 데이터, 프롬프트가 한국어, 영어, 일본어로 있습니다. 한국어가 원본이며 기본이고, 나머지는 `APP_ENABLED_LANGUAGES=ko,en,ja` 로 엽니다. `LanguageDriftTest` 가 한국어 원본의 해시를 번역 파일 옆(`_sources.json`)에 기록해 번역이 어긋나면 실패합니다.

실행: `docker compose -f docker-compose.dev.yml up -d` 로 MySQL 을 띄우고, `./gradlew test`(Docker 필요)로 시험을 돌립니다.

라이선스: 모든 권리 보유, 열람 전용입니다 (`LICENSE`).
