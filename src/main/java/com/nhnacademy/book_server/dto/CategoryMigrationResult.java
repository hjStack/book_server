package com.nhnacademy.book_server.dto;

/**
 * 카테고리 매핑 배치 결과. 도서 수와 매핑 수는 단위가 다르다 (소분류 + 대분류 저장 = 도서 1권, 매핑 2건).
 *
 * @param failedBooks    저장에 실패해 롤백된 도서 수 (classifiedBooks에 포함)
 * @param failedMappings 저장에 실패해 롤백된 매핑 수
 */
public record CategoryMigrationResult(
        long totalBooks,
        long classifiedBooks,
        long unclassifiedBooks,
        long savedMappings,
        long duplicateMappings,
        long failedBooks,
        long failedMappings,
        long elapsedMillis
) {
    public double booksPerSecond() {
        return elapsedMillis == 0 ? 0 : totalBooks * 1000.0 / elapsedMillis;
    }
}
