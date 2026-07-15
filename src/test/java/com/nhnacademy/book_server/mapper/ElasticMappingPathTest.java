package com.nhnacademy.book_server.mapper;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import static org.junit.jupiter.api.Assertions.*;

class ElasticMappingPathTest {

    @Test
    void 실제_매핑파일은_analysis_하위에_존재한다() {
        assertTrue(new ClassPathResource("Elastic/analysis/high-five.json").exists());
    }

    @Test
    void ElasticSearchConfig가_참조하는_경로에는_파일이_없다() {
        // ElasticSearchConfig.createBookIndex()가 참조하는 경로
        assertFalse(new ClassPathResource("Elastic/high-five.json").exists());
    }
}