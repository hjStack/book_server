package com.nhnacademy.book_server.config;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;

@Slf4j
@Component
@RequiredArgsConstructor
public class ElasticSearchConfig {

    private static final String INDEX = "high-five";
    private static final String MAPPING_PATH = "Elastic/analysis/high-five.json";

    private final ElasticsearchClient client;

    @PostConstruct
    public void createBookIndex() {
        ClassPathResource resource = new ClassPathResource(MAPPING_PATH);

        // 매핑 파일 부재는 설정 오류 → 기동 중단
        if (!resource.exists()) {
            throw new IllegalStateException(
                    "ES 매핑 파일을 찾을 수 없습니다: " + MAPPING_PATH);
        }

        try {
            if (client.indices().exists(e -> e.index(INDEX)).value()) {
                log.info("ES: {} 이미 존재", INDEX);
                return;
            }
            try (InputStream jsonStream = resource.getInputStream()) {
                client.indices().create(c -> c.index(INDEX).withJson(jsonStream));
                log.info("ES: {} 생성 완료 (매핑 적용)", INDEX);
            }
        } catch (IOException e) {
            // ES 연결 실패는 허용 — 원래 의도 유지
            log.warn("ES 연결 실패. 서버는 계속 실행합니다.", e);
        }
    }
}