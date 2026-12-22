package dev.abandoned.aigame.vectors.util;

/** 벡터 양자화와 코사인 계산. 검색 점수가 원본과 같도록 Node/TS vectorMath 를 1:1 이식. */
public final class VectorMath {
    private VectorMath() {}

    /** 양자화 결과 (int8 값, 역스케일). */
    public record Quantized(byte[] values, double scale) {}

    /**
     * [1] 대칭 int8 양자화
     *
     * <p>반환 scale 은 역스케일 (원본과 동일). 바이트 범위를 넘는 값은 256 기준으로 래핑된다.
     */
    public static Quantized quantize(double[] vec) {
        double maxAbs = 0;
        for (double v : vec) {
            double a = Math.abs(v);
            if (a > maxAbs) maxAbs = a;
        }
        double scale = maxAbs == 0 ? 1 : 127 / maxAbs;
        byte[] q = new byte[vec.length];
        for (int i = 0; i < vec.length; i++) {
            q[i] = (byte) (int) jsRound(vec[i] * scale); // Int8Array 대입처럼 256 기준 래핑
        }
        return new Quantized(q, 1 / scale);
    }

    /**
     * [2] JS Math.round 재현 (0.5 는 +무한대 방향 반올림)
     */
    static double jsRound(double x) {
        return Math.floor(x + 0.5);
    }

    /**
     * [3] 질의 길이 기준 코사인 유사도 계산
     *
     * <p>저장 벡터가 질의보다 짧으면 JS 처럼 NaN 반환 (threshold 비교를 통과하지 못함). 한쪽 노름이 0이면 0.
     */
    public static double cosine(double[] query, byte[] stored) {
        double dot = 0, mA = 0, mB = 0;
        for (int i = 0; i < query.length; i++) {
            if (i >= stored.length) return Double.NaN;
            double a = query[i];
            double b = stored[i];
            dot += a * b;
            mA += a * a;
            mB += b * b;
        }
        if (mA == 0 || mB == 0) return 0;
        return dot / (Math.sqrt(mA) * Math.sqrt(mB));
    }
}
