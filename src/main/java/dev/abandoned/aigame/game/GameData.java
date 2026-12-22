package dev.abandoned.aigame.game;

import java.util.LinkedHashMap;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 게임 정적 데이터(설정, NPC DB, 상수) 조회 계약. 원본 constants.ts 이식.
 * 기본 구현은 resources/game/ko 의 마크다운과 JSON 을 읽는다.
 */
public interface GameData {

    /**
     * [1] 서사 생성 모델명 반환
     */
    String narrativeModel();

    /**
     * [2] 상태 갱신 모델명 반환
     */
    String statusModel();

    /**
     * [3] 뉴럴링크 상태창 머리말 반환
     */
    String neuralLinkStatusHeader();

    /**
     * [4] Rowan 승격 시 배경 설정 반환
     */
    String rowanPromotedBackground();

    /**
     * [5] Rowan 승격 시 관계 설정 반환
     */
    String rowanPromotedRelation();

    /**
     * [6] 출처별 마일스톤 팝업 문구 조회
     *
     * @param source 출처 ("NOA", "ROWAN", "ECHO")
     * @return 호감도 기준값 오름차순 문구 맵
     */
    java.util.SortedMap<Integer, String> milestoneMessages(String source);

    /**
     * [7] Rowan 이스터에그 활성 중 Noa 배경을 대체하는 문구 반환
     */
    String rowanWarningText();

    /**
     * [8] Rowan 이스터에그 중 플레이어가 Noa 이름을 입력했을 때 Rowan의 응답 목록 반환
     */
    List<String> rowanInputWarnings();

    /**
     * [9] Noa 언급으로 간주하는 단어 목록 반환 (Rowan 이스터에그 활성 중 차단 대상)
     */
    List<String> forbiddenNoaTerms();

    /**
     * [10] 이름 -> id 맵 반환
     *
     * <p>원본 삽입 순서 유지 필수 (TS 코드가 Object.entries 순서로 조회).
     */
    LinkedHashMap<String, String> nameToIdMap();

    /**
     * [11] CORE_LORE_DATA 반환 (템플릿 + 추가 NPC)
     *
     * <p>{{PLAYER_NAME}} 자리표시자는 치환 전 상태.
     */
    List<ObjectNode> coreLoreData();

    /**
     * [12] EXTRA_NPC_DATA 반환
     */
    List<ObjectNode> extraNpcData();

    /** 인물 id 의 외형 (키, 몸무게, 머리색, 눈색, 기타). 없으면 null. 프롬프트와 갤러리 전용이며 인물 데이터에는 들어 있지 않다 */
    /**
     * [13] 게임 언어의 데이터 묶음 반환. 해당 언어 파일이 없는 항목은 한국어 원본을 쓴다. 기본 구현은 언어 구분이 없어 자기 자신을 돌려준다.
     *
     * @param lang 언어 코드 (없거나 기본 언어면 한국어 원본)
     */
    default GameData forLanguage(String lang) { return this; }

    default tools.jackson.databind.node.ObjectNode lookOf(String id) { return null; }

    /** 인물 id 의 영문 이름 (화면 보조 표기와 영문 별칭용). 없으면 null. AI 프롬프트와 인물 데이터에는 없다 */
    default String englishNameOf(String id) { return null; }

    /** 프롬프트에 들어가는 고정 문구: 장기 기억 머리글 */
    default String memoryRecoveryHeader() { return "[ 신경망 복구 데이터 (장기 기억) ]"; }

    /** 프롬프트에 들어가는 고정 문구: 정체가 드러나기 전 Echo의 배경 */
    default String echoErasedRecord() { return "반토르에 의해 말소된 기록. Alex의 죽은 첫사랑으로만 알려짐."; }

    /** 프롬프트에 들어가는 고정 문구: 관계가 하나도 없을 때 */
    default String noRelationsText() { return "없음"; }

    /** 인물 id 의 한자 이름 (일본어 인물 도감에만 보임, 없으면 null) */
    default String kanjiNameOf(String id) { return null; }

    /** 이 데이터 묶음의 언어 코드 (한국어 원본은 ko) */
    default String language() { return "ko"; }

    /** 인물 id 의 만난 뒤 외형 (없으면 null). Echo처럼 등장 단계에 따라 몸무게 등이 달라지는 인물만 가진다 */
    default tools.jackson.databind.node.ObjectNode lookAfterOf(String id) { return null; }

    /** 인물 id 의 만난 뒤 외모 (없으면 null). Echo처럼 등장 단계에 따라 외모가 달라지는 인물만 가진다 */
    default String appearanceAfterOf(String id) { return null; }

    /** 인물 id 의 나이 비고 (예: 14세에 사망 처리됨). 없으면 null */
    default String ageNoteOf(String id) { return null; }

    /** 인물 id 의 비밀 설정 (AI 프롬프트 전용, 없으면 null). 화면과 저장된 상태에는 절대 내보내지 않는다 */
    default String secretNoteOf(String id) { return null; }

    /** 미공개 인물(외부 인물 형식). 만남이 확정된 세션에서만 쓴다. 기본은 없음 */
    default List<ObjectNode> hiddenNpcData() { return List.of(); }

    /** 미공개 인물의 코어 DB 형식 (만남 시 세션의 핵심 데이터에 합침). 기본은 없음 */
    default List<ObjectNode> hiddenCoreData() { return List.of(); }

    /**
     * [13] _CORE_LORE_DATA_TEMPLATE 반환
     */
    List<ObjectNode> coreLoreTemplate();

    /**
     * [14] PRESET_CHARACTERS 반환
     */
    JsonNode presetCharacters();

    /**
     * [15] LEGACY_LORE_DATA 반환
     *
     * <p>구조: {worldInfo:{title,content}, characters:[{name,status,age,gender,tier,isSpecial?,background}]}
     */
    JsonNode legacyLoreData();

    /**
     * [16] 보육원 설정 반환
     */
    JsonNode orphanageLore();

    /**
     * [17] 패밀리 설정 반환
     */
    JsonNode famLore();

    /**
     * [18] C.P. 시스템 매뉴얼 설정 반환
     */
    JsonNode cpSystemManualLore();

    /**
     * [19] 갤러리 데이터 반환
     *
     * <p>구조: gallery.json {categories:{top,sub}, items:[...], rules:{갤러리/추가 NPC 매뉴얼 문구}}
     */
    JsonNode galleryData();

    /**
     * [20] 숨김 캐릭터 초상화 바이트 조회
     *
     * <p>공개 폴더 밖에 보관. noa, echo 외 id 는 허용하지 않는다.
     *
     * @param id 캐릭터 id ("noa" 또는 "echo")
     * @return JPEG 바이트
     */
    byte[] portrait(String id);

    /**
     * 갤러리 항목(gallery.json 의 images[].file, images[].thumb, 항목 thumb)에 선언된 비밀 이미지 파일 읽기. 선언되지 않은 파일 이름은 거부한다 (경로 조작 방지).
     *
     * @throws IllegalArgumentException 선언되지 않은 파일일 때 발생
     */
    byte[] secretImage(String file);

    /**
     * [21] C.P. 시스템 매뉴얼 반환
     *
     * <p>manual.json 의 세 변형 {ROWAN, NOA, DEFAULT}. {{PLAYER_NAME}} 치환 전 상태.
     */
    JsonNode manualData();

    /**
     * [22] 캐릭터 매뉴얼의 Rowan 평가 문구 반환
     *
     * <p>구조: rowan-evaluations.json {fixed:{id:text}, random:[text]}
     */
    JsonNode rowanEvaluations();

    /**
     * [23] Rowan 모드의 Rowan 욕설 문구 반환
     *
     * <p>구조: rowan-insults.json {registry:[text], lore:[text], specific:{loreName:text}}
     */
    JsonNode rowanInsults();
}
