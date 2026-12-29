package com.nhnacademy.book_server.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nhnacademy.book_server.config.CacheConfig;
import com.nhnacademy.book_server.config.ClockConfig;
import com.nhnacademy.book_server.dto.BookInfoDto;
import com.nhnacademy.book_server.dto.BookResponse;
import com.nhnacademy.book_server.dto.request.BookUpdateRequest;
import com.nhnacademy.book_server.entity.Book;
import com.nhnacademy.book_server.feign.OrderFeignClient;
import com.nhnacademy.book_server.listener.BookCacheEventListener;
import com.nhnacademy.book_server.repository.BookRepository;
import com.nhnacademy.book_server.service.category.CategoryMigrationService;
import com.nhnacademy.book_server.service.search.ElasticService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** 일회용 MySQL과 Redis에서 이달의 신간 캐시를 검증하는 통합 테스트 (mvn verify, Docker 필요). */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(RedisAutoConfiguration.class)
@Import({BookService.class, BookRankingService.class, CategoryMigrationService.class, CacheConfig.class,
        BookCacheEventListener.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED) // 커밋 후 무효화를 검증하기 위해 테스트 트랜잭션 비활성화
@Testcontainers
class NewBooksCacheIT {

    @Container
    private static final GenericContainer<?> REDIS =
            new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Container
    private static final GenericContainer<?> MYSQL = new GenericContainer<>("mysql:8.0")
            .withEnv("MYSQL_ROOT_PASSWORD", "test").withEnv("MYSQL_DATABASE", "book")
            .withExposedPorts(3306)
            .waitingFor(Wait.forLogMessage(".*ready for connections.*port: 3306.*", 1))
            .withStartupTimeout(Duration.ofMinutes(2));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.datasource.url", () -> "jdbc:mysql://%s:%d/book?allowPublicKeyRetrieval=true&useSSL=false"
                .formatted(MYSQL.getHost(), MYSQL.getMappedPort(3306)));
        registry.add("spring.datasource.driverClassName", () -> "com.mysql.cj.jdbc.Driver");
        registry.add("spring.datasource.username", () -> "root");
        registry.add("spring.datasource.password", () -> "test");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.MySQLDialect");
    }

    @Autowired private BookService bookService;
    @Autowired private BookRepository bookRepository;
    @Autowired private StringRedisTemplate redisTemplate;
    @Autowired private TransactionTemplate transactionTemplate;

    @MockitoBean private Clock clock;
    @MockitoBean private ObjectMapper objectMapper;
    @MockitoBean private ElasticService elasticService;
    @MockitoBean private OrderFeignClient orderFeignClient;

    @BeforeEach
    void setUp() {
        bookRepository.deleteAll();
        redisTemplate.delete(redisTemplate.keys("*"));
        setToday("2026-03-15");
        for (int day = 1; day <= 12; day++) {
            save("도서" + day, "2026-03-%02d".formatted(day));
        }
    }

    @Test
    @DisplayName("size별로 캐시 키가 분리되고 각각 올바른 개수를 반환")
    void separatesCacheBySize() {
        assertThat(bookService.getNewBooks(5)).hasSize(5);
        assertThat(bookService.getNewBooks(10)).hasSize(10);

        assertThat(newBooksKeys()).containsExactlyInAnyOrder("newBooks::2026-03-15:5", "newBooks::2026-03-15:10");
        assertThat(redisTemplate.getExpire("newBooks::2026-03-15:5", TimeUnit.SECONDS)).isBetween(3_590L, 3_600L);
    }

    @Test
    @DisplayName("캐시가 있으면 DB를 다시 조회하지 않고 같은 응답을 반환")
    void reusesCache() {
        List<BookResponse> first = bookService.getNewBooks(5);
        bookRepository.deleteAll(); // 이벤트 없이 직접 삭제

        assertThat(bookService.getNewBooks(5)).isEqualTo(first);
        assertThat(bookService.getNewBooks(10)).isEmpty(); // 캐시되지 않은 size는 DB 조회
    }

    @Test
    @DisplayName("날짜가 바뀌면 새로 조회하고, 달이 바뀌면 지난달 도서를 제외")
    void separatesCacheByDate() {
        save("16일 출간", "2026-03-16");
        assertThat(titles(5)).doesNotContain("16일 출간");

        setToday("2026-03-16");
        assertThat(titles(5)).startsWith("16일 출간");

        setToday("2026-04-01");
        assertThat(titles(5)).isEmpty();
    }

    @Test
    @DisplayName("도서 등록, 수정, 삭제 시 모든 size의 캐시가 무효화")
    void evictsOnChange() {
        titles(5);
        titles(10);
        Long id = bookService.createBook(BookInfoDto.builder().isbn("new").title("새 도서").publisher("출판사")
                .price(1000).description("").publishedDate(LocalDate.of(2026, 3, 15)).build()).getId();
        assertThat(newBooksKeys()).isEmpty();
        assertThat(titles(5)).startsWith("새 도서");

        BookUpdateRequest update = new BookUpdateRequest();
        update.setPublishedDate("2026-03-16"); // 미래로 변경
        bookService.updateBook(id, update);
        assertThat(titles(5)).startsWith("도서12");

        bookService.deleteBook(bookRepository.findByIsbn13("도서12").orElseThrow().getId());
        assertThat(titles(5)).startsWith("도서11");
    }

    @Test
    @DisplayName("변경이 커밋되기 전이나 롤백된 경우에는 캐시를 비우지 않음")
    void doesNotEvictBeforeCommit() {
        titles(5);
        Long id = bookRepository.findByIsbn13("도서1").orElseThrow().getId();
        BookUpdateRequest update = new BookUpdateRequest();
        update.setTitle("변경");

        transactionTemplate.executeWithoutResult(status -> {
            bookService.updateBook(id, update);
            assertThat(newBooksKeys()).hasSize(1);
            status.setRollbackOnly();
        });

        assertThat(newBooksKeys()).hasSize(1);
    }

    private List<String> titles(int size) {
        return bookService.getNewBooks(size).stream().map(BookResponse::title).toList();
    }

    private Set<String> newBooksKeys() {
        return redisTemplate.keys("newBooks::*");
    }

    private void setToday(String date) {
        when(clock.getZone()).thenReturn(ClockConfig.SERVICE_ZONE);
        when(clock.instant()).thenReturn(
                LocalDateTime.parse(date + "T00:00:00").atZone(ClockConfig.SERVICE_ZONE).toInstant());
    }

    private void save(String title, String publishedDate) {
        bookRepository.save(Book.builder().isbn13(title).title(title).price(1000).content("")
                .publishedDate(publishedDate).build());
    }
}
