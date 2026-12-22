package dev.abandoned.aigame.common;

import java.io.IOException;

import org.springframework.http.MediaType;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

/** 요청 본문 10 MB 상한 (Node 서버의 express.json({limit:"10mb"}) 과 동일). 초과 시 413 {"error":"Payload too large."}. */
public class BodySizeLimitFilter extends OncePerRequestFilter {

    public static final long LIMIT = 10L * 1024 * 1024;

    /**
     * [1] 본문 크기 상한 검사
     *
     * Content-Length 가 상한 초과면 즉시 413 반환. 헤더가 없거나 거짓인 요청은 읽는 바이트 수로 다시 차단.
     */
    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        if (req.getContentLengthLong() > LIMIT) {
            res.setStatus(413);
            res.setContentType(MediaType.APPLICATION_JSON_VALUE);
            res.setCharacterEncoding("UTF-8");
            res.getWriter().write("{\"error\":\"Payload too large.\"}");
            return;
        }
        chain.doFilter(new Limited(req), res);
    }

    /** 읽은 바이트 수를 세어 LIMIT 초과 시 PayloadTooLargeException 을 던지는 요청 래퍼. */
    private static final class Limited extends HttpServletRequestWrapper {
        Limited(HttpServletRequest r) { super(r); }

        /**
         * [1] 바이트 수 집계 입력 스트림 반환
         *
         * @throws PayloadTooLargeException 누적 읽기량이 LIMIT 초과 시 발생
         */
        @Override
        public ServletInputStream getInputStream() throws IOException {
            ServletInputStream in = super.getInputStream();
            return new ServletInputStream() {
                long count;
                private void add(long n) throws IOException {
                    if (n > 0 && (count += n) > LIMIT) throw new PayloadTooLargeException();
                }
                @Override public int read() throws IOException { int b = in.read(); if (b >= 0) add(1); return b; }
                @Override public int read(byte[] b, int off, int len) throws IOException { int n = in.read(b, off, len); add(n); return n; }
                @Override public boolean isFinished() { return in.isFinished(); }
                @Override public boolean isReady() { return in.isReady(); }
                @Override public void setReadListener(ReadListener l) { in.setReadListener(l); }
            };
        }
    }
}
