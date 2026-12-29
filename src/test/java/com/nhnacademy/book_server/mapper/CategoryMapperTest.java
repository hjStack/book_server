package com.nhnacademy.book_server.mapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class CategoryMapperTest {

    @ParameterizedTest
    @CsvSource({"8, 1", "9, 2", "10, 3", "11, 4", "12, 5", "13, 6", "14, 7"})
    @DisplayName("getParentId: 소분류 ID를 넣으면 매핑된 대분류 ID를 반환해야 한다")
    void getParentId_Child_ReturnsParent(int categoryId, int parentId) {
        assertThat(CategoryMapper.getParentId(categoryId)).isEqualTo(parentId);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7})
    @DisplayName("getParentId: 대분류 ID(1~7)를 넣으면 0을 반환해야 한다")
    void getParentId_Parent_ReturnsZero(int categoryId) {
        assertThat(CategoryMapper.getParentId(categoryId)).isZero();
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 15, 999})
    @DisplayName("getParentId: 존재하지 않는 ID는 임의의 부모(1)가 아니라 0을 반환해야 한다")
    void getParentId_Unknown_ReturnsZero(int categoryId) {
        assertThat(CategoryMapper.getParentId(categoryId)).isZero();
    }

    @ParameterizedTest
    @CsvSource({
            "맛있는 자바 프로그래밍, 10",
            "공업수학 기초, 14",
            "토익 실전 1000제, 13",
            "어느 소설가의 하루, 8",
            "부동산 투자 입문, 9",
            "조선의 역사, 11",
            "어린이 그림책, 12"
    })
    @DisplayName("findCategoryId: 한글 키워드로 소분류를 찾는다")
    void findCategoryId_Korean(String title, int expected) {
        assertThat(CategoryMapper.findCategoryId(title)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
            "effective java, 10",
            "Effective Java, 10",
            "EFFECTIVE JAVA, 10",
            "Learning JavaScript, 10",
            "PHP & MySQL, 10",
            "NoSQL DBMS 연구, 10",
            "AI는 어떻게 학습할까, 10",
            "Python3 시작하기, 10",
            "2024 NCS 직업기초능력, 13",
            "SF 수호지, 8",
            "sf 걸작선, 8",
            "IT 자원 가상화 기술, 3",
            "'  java  ', 10"
    })
    @DisplayName("findCategoryId: 영문 키워드는 대소문자와 앞뒤 공백에 상관없이 찾는다")
    void findCategoryId_English(String title, int expected) {
        assertThat(CategoryMapper.findCategoryId(title)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Captain Rice and Friends",        // ai
            "Brain computations",              // ai
            "Medical laws",                    // aws
            "The Old Javanese Tantu",          // java
            "Do it by myself",                 // IT (대명사)
            "It will be breakfast at Tiffany", // IT (대명사)
            "Digital item"                     // IT (단어 일부)
    })
    @DisplayName("findCategoryId: 영문 키워드가 다른 단어의 일부이면 분류하지 않는다")
    void findCategoryId_EnglishSubstring(String title) {
        assertThat(CategoryMapper.findCategoryId(title)).isNull();
    }

    @ParameterizedTest
    @CsvSource({
            "측정의 자동화, ",                // 동화(8)
            "자기계발과 선의 만남, ",          // 기계(14)
            "전국해양문화학자대회, 4",         // 화학(14) -> 문화(4)
            "물리치료사 국가시험 예상문제집, 6", // 물리(14) -> 문제집(6)
            "돈키호테, ",                   // 돈(9)
            "혼돈과 격동의 역사, 11",         // 돈(9) -> 역사(11)
            "자동화 시대의 동화, 8"            // 제외 단어 외에 키워드가 따로 있으면 분류
    })
    @DisplayName("findCategoryId: 뜻이 다른 합성어에 포함된 한글 키워드는 무시한다")
    void findCategoryId_ExcludedWords(String title, Integer expected) {
        assertThat(CategoryMapper.findCategoryId(title)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
            "자바로 배우는 수학, 10",    // 10, 14
            "수학 자격증, 14",         // 14, 13
            "영어 소설 읽기, 13",       // 13, 8
            "경제 소설, 8",            // 8, 9
            "기업의 역사, 9",          // 9, 11
            "만화 한국사, 11",         // 11, 12
            "컴퓨터 관리, 2"           // 2, 3 (대분류끼리)
    })
    @DisplayName("findCategoryId: 여러 카테고리와 일치하면 정해진 우선순위를 따른다")
    void findCategoryId_Priority(String title, int expected) {
        assertThat(CategoryMapper.findCategoryId(title)).isEqualTo(expected);
    }

    @Test
    @DisplayName("findCategoryId: 대분류 키워드가 앞에 있어도 소분류를 먼저 찾는다")
    void findCategoryId_ChildFirst() {
        assertThat(CategoryMapper.findCategoryId("컴퓨터 문화와 코딩")).isEqualTo(10);
    }

    @ParameterizedTest
    @CsvSource({
            "세계 문제 작품집, 1", "성공하는 습관, 2", "컴퓨터 구조, 3", "대중문화 읽기, 4",
            "놀이의 힘, 5", "필기 핵심 정리, 6", "공룡 대백과, 7"
    })
    @DisplayName("findCategoryId: 소분류가 없으면 대분류를 찾고, 대분류에는 부모가 없다")
    void findCategoryId_ParentFallback(String title, int expected) {
        assertThat(CategoryMapper.findCategoryId(title)).isEqualTo(expected);
        assertThat(CategoryMapper.getParentId(expected)).isZero();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\t\n", "아무런 키워드도 없는 쌩뚱맞은 제목"})
    @DisplayName("findCategoryId: 제목이 없거나 매칭되는 키워드가 없으면 null을 반환해야 한다")
    void findCategoryId_Unclassified(String title) {
        assertThat(CategoryMapper.findCategoryId(title)).isNull();
    }

    @Test
    @DisplayName("findCategoryId: 서버 기본 로케일이 터키어여도 결과가 같다 (I -> ı 변환 방지)")
    void findCategoryId_LocaleIndependent() {
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertThat(CategoryMapper.findCategoryId("AI 시대")).isEqualTo(10);
        } finally {
            Locale.setDefault(original);
        }
    }
}
