package com.nhnacademy.book_server.repository;

import com.nhnacademy.book_server.entity.Book;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 오늘이 2026-03-15일 때의 이달의 신간 쿼리를 H2에서 검증한다. */
@DataJpaTest
class BookRepositoryNewBooksTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 3, 15);

    @Autowired
    private BookRepository bookRepository;

    @Test
    @DisplayName("ID 순서와 출판일 순서가 달라도 출판일 최신순, 같은 출판일이면 ID 내림차순")
    void ordersByPublishedDateThenId() {
        save("최신", "2026-03-15");
        save("같은 날 먼저 등록", "2026-03-10");
        save("같은 날 나중 등록", "2026-03-10");
        save("가장 오래됨", "2026-03-01"); // ID는 가장 크지만 마지막 순서

        assertThat(findTitles(10)).containsExactly("최신", "같은 날 나중 등록", "같은 날 먼저 등록", "가장 오래됨");
    }

    @Test
    @DisplayName("이번 달 1일부터 오늘까지만 조회하고 지난달과 미래 출간 도서는 제외")
    void onlyThisMonthUntilToday() {
        save("지난달 말일", "2026-02-28");
        save("작년 같은 달", "2025-03-10");
        save("이달 1일", "2026-03-01");
        save("오늘", "2026-03-15");
        save("내일", "2026-03-16");
        save("다음 달", "2026-04-01");

        assertThat(findTitles(10)).containsExactly("오늘", "이달 1일");
    }

    @Test
    @DisplayName("형식이 다르거나 존재하지 않는 출판일은 제외")
    void excludesInvalidDates() {
        for (String invalid : List.of("", "2026", "202603", "20260310", "2026-03", "2026-03-00", "2026-3-10",
                "2026-03-1", "2026-03-1x", "2026-03-10T00:00:00", "民國115[2026]")) {
            save(invalid, invalid);
        }
        save("정상", "2026-03-10");

        assertThat(findTitles(100)).containsExactly("정상");
    }

    @Test
    @DisplayName("size 5와 10은 각각 요청한 개수만 조회하고, 앞부분의 순위가 같음")
    void limitsBySize() {
        for (int day = 1; day <= 12; day++) {
            save("도서" + day, "2026-03-%02d".formatted(day));
        }

        List<String> five = findTitles(5);
        List<String> ten = findTitles(10);

        assertThat(five).containsExactly("도서12", "도서11", "도서10", "도서9", "도서8");
        assertThat(ten).hasSize(10).startsWith(five.toArray(String[]::new));
    }

    @Test
    @DisplayName("이달의 신간이 없으면 빈 리스트 반환")
    void empty() {
        save("작년", "2025-12-31");

        assertThat(findTitles(5)).isEmpty();
    }

    private List<String> findTitles(int size) {
        List<String> dates = TODAY.withDayOfMonth(1).datesUntil(TODAY.plusDays(1)).map(LocalDate::toString).toList();
        return bookRepository.findByPublishedDateInOrderByPublishedDateDescIdDesc(dates, PageRequest.of(0, size))
                .stream().map(Book::getTitle).toList();
    }

    private void save(String title, String publishedDate) {
        bookRepository.save(Book.builder()
                .isbn13(String.valueOf(bookRepository.count())).title(title).price(1000).content("")
                .publishedDate(publishedDate).build());
    }
}
