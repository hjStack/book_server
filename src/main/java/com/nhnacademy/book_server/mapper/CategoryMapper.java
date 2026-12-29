package com.nhnacademy.book_server.mapper;

import java.util.List;
import java.util.Locale;
import java.util.Map;

public class CategoryMapper {
    private CategoryMapper() {
        throw new IllegalStateException("Utility class");
    }

    // parentId가 0이면 대분류
    private record CategoryRule(int categoryId, int parentId, List<String> keywords) {
    }

    // 위에서부터 검색해 처음 일치한 카테고리를 반환 (소분류 우선, 없으면 대분류)
    // 같은 키워드를 두 곳에 두면 아래쪽은 절대 선택되지 않으므로 한 곳에만 둔다
    private static final List<CategoryRule> CATEGORY_RULES = List.of(
            // ---------------------------------------------------------
            // 소분류
            // ---------------------------------------------------------

            // 10. IT/컴퓨터
            new CategoryRule(10, 3, List.of(
                    "프로그래밍", "개발", "자바", "java", "javascript", "파이썬", "python", "c언어", "스크립트",
                    "리눅스", "aws", "클라우드", "데이터베이스", "sql", "mysql", "nosql", "postgresql", "인공지능", "ai",
                    "웹디자인", "ui/ux", "코딩", "알고리즘", "보안", "해킹")),

            // 14. 과학/공학
            new CategoryRule(14, 7, List.of(
                    "공학", "수학", "물리", "화학", "생물", "지구", "우주", "천문",
                    "기계", "전기", "전자", "건축", "토목", "환경")),

            // 13. 외국어/수험서
            new CategoryRule(13, 6, List.of(
                    "토익", "토플", "오픽", "영어", "중국어", "일본어", "회화", "문법", "단어",
                    "수험", "자격증", "기사", "공무원", "한국사능력", "ncs", "면접")),

            // 8. 소설/시/희곡
            new CategoryRule(8, 1, List.of(
                    "소설", "에세이", "시집", "산문", "희곡", "문학",
                    "이야기", "장편", "단편", "동화", "판타지", "무협", "로맨스",
                    "추리", "미스터리", "스릴러", "공포", "SF")),

            // 9. 경제/경영
            new CategoryRule(9, 2, List.of(
                    "경제", "경영", "트렌드", "마케팅", "투자", "재테크", "주식", "부동산",
                    "부자", "돈", "창업", "비즈니스", "리더십", "기업", "회계", "세금")),

            // 11. 인문/사회/역사 (여행, 요리 포함)
            new CategoryRule(11, 4, List.of(
                    "여행", "심리", "마음", "요리", "레시피", "맛집",
                    "역사", "세계사", "한국사", "철학", "인문", "교양", "정치", "사회", "종교")),

            // 12. 유아/아동/만화
            new CategoryRule(12, 5, List.of(
                    "그림책", "만화", "코믹", "웹툰", "애니메이션",
                    "학습만화", "어린이", "유아", "초등")),

            // ---------------------------------------------------------
            // 대분류 (소분류에 안 걸린 것들을 넓은 그물로 잡음)
            // ---------------------------------------------------------
            new CategoryRule(1, 0, List.of("작품", "픽션")),                       // 소설/문학
            new CategoryRule(2, 0, List.of("혁신", "성공", "관리", "매니지먼트")),     // 경제/경영
            new CategoryRule(3, 0, List.of("IT", "컴퓨터", "소프트웨어", "하드웨어", "모바일", "앱", "인터넷")), // IT
            new CategoryRule(4, 0, List.of("문화", "생활", "예술", "미술", "음악")),   // 인문/사회
            new CategoryRule(5, 0, List.of("육아", "교육", "놀이", "태교")),          // 유아/아동
            new CategoryRule(6, 0, List.of("문제집", "참고서", "입문", "실기", "필기")), // 수험서
            new CategoryRule(7, 0, List.of("자연", "과학", "동물", "식물", "곤충", "공룡")) // 자연/과학
    );

    // 키워드를 포함하지만 뜻이 다른 단어 (도서 데이터에서 확인된 오분류)
    private static final Map<String, List<String>> EXCLUDED_WORDS = Map.of(
            "동화", List.of("자동화"),
            "기계", List.of("자기계발"),
            "화학", List.of("문화학"),
            "물리", List.of("물리치료"),
            "돈", List.of("혼돈", "돈키호테")
    );

    // 소문자로 비교하면 영어 대명사 it과 구분할 수 없어 대문자만 인정하는 키워드
    private static final String CASE_SENSITIVE_KEYWORD = "IT";

    /** 대분류이거나 등록되지 않은 ID면 0(부모 없음)을 반환한다. */
    public static int getParentId(int categoryId) {
        for (CategoryRule rule : CATEGORY_RULES) {
            if (rule.categoryId() == categoryId) {
                return rule.parentId();
            }
        }
        return 0;
    }

    /** 일치하는 키워드가 없으면 null(미분류)을 반환한다. */
    public static Integer findCategoryId(String title) {
        if (title == null || title.isBlank()) {
            return null;
        }

        String trimmedTitle = title.trim();
        String lowerTitle = trimmedTitle.toLowerCase(Locale.ROOT);

        for (CategoryRule rule : CATEGORY_RULES) {
            for (String keyword : rule.keywords()) {
                boolean matched = keyword.equals(CASE_SENSITIVE_KEYWORD)
                        ? containsKeyword(trimmedTitle, keyword)
                        : containsKeyword(lowerTitle, keyword.toLowerCase(Locale.ROOT));
                if (matched) {
                    return rule.categoryId();
                }
            }
        }
        return null;
    }

    private static boolean containsKeyword(String title, String keyword) {
        for (String excluded : EXCLUDED_WORDS.getOrDefault(keyword, List.of())) {
            title = title.replace(excluded, " ");
        }

        // 한글은 조사와 합성어 때문에 부분 일치, 영문은 brain의 ai 같은 오분류를 막기 위해 단어 단위로 일치
        for (int i = title.indexOf(keyword); i >= 0; i = title.indexOf(keyword, i + 1)) {
            boolean english = keyword.chars().allMatch(c -> c < 128);
            if (!english || (!isEnglishLetter(title, i - 1) && !isEnglishLetter(title, i + keyword.length()))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isEnglishLetter(String title, int index) {
        if (index < 0 || index >= title.length()) {
            return false;
        }
        char c = title.charAt(index);
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }
}
