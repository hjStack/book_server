package com.nhnacademy.book_server.service.Category;

import com.nhnacademy.book_server.dto.CategoryMigrationResult;
import com.nhnacademy.book_server.entity.Category;
import com.nhnacademy.book_server.repository.BookRepository;
import com.nhnacademy.book_server.repository.CategoryRepository;
import com.nhnacademy.book_server.service.category.CategoryMigrationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 일회용 MySQL에서 카테고리 매핑 배치를 검증하는 통합 테스트 (mvn verify, Docker 필요). */
@DataJpaTest(properties = "spring.jpa.show-sql=false")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(CategoryMigrationService.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED) // 페이지별 커밋과 롤백을 검증하기 위해 테스트 트랜잭션 비활성화
@Testcontainers
class CategoryMigrationServiceIT {

    private static final String JAVA = "자바의 정석";  // 10 + 부모 3
    private static final String NOVEL = "단편 소설집"; // 8 + 부모 1
    private static final String COMPUTER = "컴퓨터 구조"; // 대분류 3만
    private static final String UNKNOWN = "키워드 없는 제목";

    @Container
    private static final GenericContainer<?> MYSQL = new GenericContainer<>("mysql:8.0")
            .withEnv("MYSQL_ROOT_PASSWORD", "test").withEnv("MYSQL_DATABASE", "book")
            .withExposedPorts(3306)
            .waitingFor(Wait.forLogMessage(".*ready for connections.*port: 3306.*", 1))
            .withStartupTimeout(Duration.ofMinutes(2));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () ->
                "jdbc:mysql://%s:%d/book?allowPublicKeyRetrieval=true&useSSL=false&rewriteBatchedStatements=true"
                        .formatted(MYSQL.getHost(), MYSQL.getMappedPort(3306)));
        registry.add("spring.datasource.driverClassName", () -> "com.mysql.cj.jdbc.Driver");
        registry.add("spring.datasource.username", () -> "root");
        registry.add("spring.datasource.password", () -> "test");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.MySQLDialect");
    }

    @Autowired private CategoryMigrationService service;
    @Autowired private BookRepository bookRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TransactionTemplate transactionTemplate;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("DROP TRIGGER IF EXISTS fail_book");
        jdbcTemplate.update("DELETE FROM book_category");
        jdbcTemplate.update("DELETE FROM book");
        jdbcTemplate.update("DELETE FROM category");
        for (int id = 1; id <= 14; id++) {
            categoryRepository.save(new Category(id, "category" + id, id <= 7 ? 0 : id - 7, id <= 7 ? 1 : 2));
        }
    }

    @Test
    @DisplayName("분류된 도서와 미분류 도서가 섞여 있어도 끝까지 처리하고, 집계가 DB와 일치")
    void savesMixedBooks() {
        saveBooks(UNKNOWN, JAVA, UNKNOWN, NOVEL, COMPUTER, UNKNOWN, UNKNOWN);

        CategoryMigrationResult result = service.migrate(2, 3);

        assertThat(mappings()).containsExactly("2:3", "2:10", "4:1", "4:8", "5:3");
        assertCounts(result, 7, 3, 4, 5, 0, 0, 0);
        assertThat(count("SELECT COUNT(*) FROM book_category")).isEqualTo(result.savedMappings());
        assertThat(count("SELECT COUNT(DISTINCT book_id) FROM book_category")).isEqualTo(result.classifiedBooks());
        assertThat(count("SELECT COUNT(*) FROM book b WHERE NOT EXISTS "
                + "(SELECT 1 FROM book_category bc WHERE bc.book_id = b.id)")).isEqualTo(result.unclassifiedBooks());
    }

    @Test
    @DisplayName("두 번 실행해도 매핑이 늘지 않고, 이미 분류된 도서는 다시 읽지 않음")
    void isIdempotent() {
        saveBooks(JAVA, UNKNOWN, NOVEL);
        service.migrate(2, 100);
        List<String> first = mappings();

        CategoryMigrationResult second = service.migrate(2, 100);

        assertThat(mappings()).isEqualTo(first);
        assertCounts(second, 1, 0, 1, 0, 0, 0, 0);
    }

    @Test
    @DisplayName("페이지 저장 중 실패하면 그 페이지만 전부 롤백되고, 다시 실행하면 소분류와 대분류가 모두 채워짐")
    void rollsBackFailedPageOnly() {
        saveBooks(JAVA, NOVEL, JAVA, NOVEL, JAVA, NOVEL);
        // 두 번째 페이지(3, 4)에서 4번 도서의 대분류를 넣을 때 실패. 쓰기 배치가 1이라 앞의 3건은 이미 실행된 상태
        jdbcTemplate.execute("CREATE TRIGGER fail_book BEFORE INSERT ON book_category FOR EACH ROW "
                + "IF NEW.book_id = 4 AND NEW.category_id = 1 THEN "
                + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'test failure'; END IF");

        CategoryMigrationResult failed = service.migrate(2, 1);

        assertThat(mappings()).containsExactly("1:3", "1:10", "2:1", "2:8", "5:3", "5:10", "6:1", "6:8");
        assertCounts(failed, 6, 6, 0, 8, 0, 2, 4);

        jdbcTemplate.execute("DROP TRIGGER fail_book");
        CategoryMigrationResult retried = service.migrate(2, 1);

        assertCounts(retried, 2, 2, 0, 4, 0, 0, 0);
        assertThat(mappings()).hasSize(12).contains("3:3", "3:10", "4:1", "4:8");
    }

    @Test
    @DisplayName("조회한 뒤 다른 트랜잭션이 같은 매핑을 저장하면 그 매핑만 중복으로 건너뜀")
    void skipsMappingSavedByOthers() throws Exception {
        saveBooks(JAVA, NOVEL);

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<CategoryMigrationResult> migration = transactionTemplate.execute(status -> {
                // 아직 커밋하지 않았으므로 배치는 1번 도서를 카테고리가 없는 도서로 조회하고, INSERT에서 대기
                jdbcTemplate.update("INSERT INTO book_category (book_id, category_id) VALUES (1, 10)");
                Future<CategoryMigrationResult> future = executor.submit(() -> service.migrate(10, 100));
                awaitLockWait();
                return future;
            });

            assertCounts(migration.get(), 2, 2, 0, 3, 1, 0, 0);
        }
        assertThat(mappings()).containsExactly("1:3", "1:10", "2:1", "2:8");
    }

    @Test
    @DisplayName("두 인스턴스가 동시에 실행해도 중복과 누락이 없음")
    void concurrentInstances() throws Exception {
        saveBooks(IntStream.range(0, 300).mapToObj(i -> i % 3 == 0 ? UNKNOWN : JAVA).toArray(String[]::new));
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            List<Future<CategoryMigrationResult>> futures = IntStream.range(0, 2).mapToObj(i -> executor.submit(() -> {
                // synchronized가 공유되지 않도록 서로 다른 객체 사용
                CategoryMigrationService instance = new CategoryMigrationService(
                        bookRepository, categoryRepository, jdbcTemplate, transactionTemplate);
                start.await();
                return instance.migrate(20, 100);
            })).toList();
            start.countDown();

            long saved = 0;
            for (Future<CategoryMigrationResult> future : futures) {
                saved += future.get().savedMappings();
                assertThat(future.get().failedMappings()).isZero();
            }
            assertThat(saved).isEqualTo(400);
        }
        assertThat(mappings()).hasSize(400);
    }

    @Test
    @DisplayName("book_category의 복합 PK와 외래 키가 중복 매핑과 존재하지 않는 참조를 거부")
    void constraints() {
        saveBooks(JAVA);
        service.migrate();
        String insert = "INSERT INTO book_category (book_id, category_id) VALUES (?, ?)";

        assertThatThrownBy(() -> jdbcTemplate.update(insert, 1, 10)).isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(insert, 1, 999)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(insert, 999, 10)).isInstanceOf(DataIntegrityViolationException.class);
    }

    private void saveBooks(String... titles) {
        for (int i = 0; i < titles.length; i++) {
            jdbcTemplate.update("INSERT INTO book (id, isbn13, title, price, content, published_date, review_count, "
                    + "average_rating, sales_volume) VALUES (?, ?, ?, 0, '', '', 0, 0, 0)", i + 1, "isbn" + i, titles[i]);
        }
    }

    private List<String> mappings() {
        return jdbcTemplate.queryForList("SELECT CONCAT(book_id, ':', category_id) FROM book_category "
                + "ORDER BY book_id, category_id", String.class);
    }

    private long count(String sql) {
        return jdbcTemplate.queryForObject(sql, Long.class);
    }

    private void awaitLockWait() {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (count("SELECT COUNT(*) FROM performance_schema.data_lock_waits") == 0) {
            assertThat(System.nanoTime()).as("배치가 잠금 대기에 들어가지 않음").isLessThan(deadline);
            Thread.onSpinWait();
        }
    }

    private static void assertCounts(CategoryMigrationResult result, long total, long classified, long unclassified,
                                     long saved, long duplicate, long failedBooks, long failedMappings) {
        assertThat(result).usingRecursiveComparison().ignoringFields("elapsedMillis").isEqualTo(
                new CategoryMigrationResult(total, classified, unclassified, saved, duplicate,
                        failedBooks, failedMappings, 0));
    }
}
