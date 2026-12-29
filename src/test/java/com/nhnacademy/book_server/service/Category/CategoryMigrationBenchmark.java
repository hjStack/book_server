package com.nhnacademy.book_server.service.Category;

import com.nhnacademy.book_server.dto.BookTitle;
import com.nhnacademy.book_server.dto.CategoryMigrationResult;
import com.nhnacademy.book_server.entity.Book;
import com.nhnacademy.book_server.entity.Category;
import com.nhnacademy.book_server.mapper.CategoryMapper;
import com.nhnacademy.book_server.repository.BookRepository;
import com.nhnacademy.book_server.repository.CategoryRepository;
import com.nhnacademy.book_server.service.category.CategoryMigrationService;
import com.opencsv.CSVReader;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ParameterizedPreparedStatementSetter;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.io.BufferedReader;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.*;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 카테고리 매핑 배치의 개선 전/후와 페이지 크기, 쓰기 배치 크기별 비교. 이름이 *Test, *IT가 아니므로 일반 빌드에서는 실행되지 않는다.
 *
 * <pre>
 * mvn test -Dtest=CategoryMigrationBenchmark -Dbench.books=10000 -Dbench.rewrite=true   (Docker 필요)
 *   bench.books    도서 수 (기본 10000). book.csv보다 많으면 제목을 반복해서 채운다
 *   bench.rewrite  JDBC URL의 rewriteBatchedStatements 값 (기본 true)
 *   bench.rounds   준비 실행 1회를 제외한 측정 횟수 (기본 3)
 *   bench.only     이름이 이 정규식과 일치하는 항목만 실행
 * </pre>
 */
@DataJpaTest(properties = {"spring.jpa.show-sql=false", "logging.level.root=ERROR"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Testcontainers
class CategoryMigrationBenchmark {

    private static final int BOOKS = Integer.getInteger("bench.books", 10_000);
    private static final int ROUNDS = Integer.getInteger("bench.rounds", 3);
    private static final boolean REWRITE = Boolean.parseBoolean(System.getProperty("bench.rewrite", "true"));
    private static final Pattern ONLY = Pattern.compile(System.getProperty("bench.only", ""));
    private static final Path CSV = Path.of("src/main/resources/Data/book.csv");

    @Container
    private static final GenericContainer<?> MYSQL = new GenericContainer<>("mysql:8.0")
            .withEnv("MYSQL_ROOT_PASSWORD", "test").withEnv("MYSQL_DATABASE", "bench")
            .withCommand("--innodb-buffer-pool-size=1G") // 커밋 내구성 설정은 MySQL 기본값 유지
            .withExposedPorts(3306)
            .waitingFor(Wait.forLogMessage(".*ready for connections.*port: 3306.*", 1))
            .withStartupTimeout(Duration.ofMinutes(2));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () ->
                "jdbc:mysql://%s:%d/bench?allowPublicKeyRetrieval=true&useSSL=false&rewriteBatchedStatements=%s"
                        .formatted(MYSQL.getHost(), MYSQL.getMappedPort(3306), REWRITE));
        registry.add("spring.datasource.driverClassName", () -> "com.mysql.cj.jdbc.Driver");
        registry.add("spring.datasource.username", () -> "root");
        registry.add("spring.datasource.password", () -> "test");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.MySQLDialect");
    }

    @Autowired private BookRepository bookRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private DataSource dataSource;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private EntityManager entityManager;

    private CountingJdbcTemplate jdbc;

    private record Row(String title, String content) {
    }

    private record Measurement(double millis, long selects, long inserts, long batches, double allocatedMb) {
    }

    @Test
    void compare() throws Exception {
        jdbc = new CountingJdbcTemplate(dataSource, false);
        for (int id = 1; id <= 14; id++) {
            categoryRepository.save(new Category(id, "category" + id, id <= 7 ? 0 : id - 7, id <= 7 ? 1 : 2));
        }
        List<Row> rows = readCsv();

        // 1. 실제 데이터 그대로 (미분류 포함)
        insertBooks(rows);
        recordLegacyFailure();
        Map<String, LongSupplier> mixed = new LinkedHashMap<>();
        mixed.put("개선 후 page=1000 write=500", () -> improved(jdbc, 1_000, 500));
        measure("미분류 포함", mixed);

        // 2. 개선 전 코드도 완료할 수 있도록 분류되는 도서만 사용
        insertBooks(rows.stream().filter(row -> CategoryMapper.findCategoryId(row.title()) != null).toList());
        Map<String, LongSupplier> classified = new LinkedHashMap<>();
        classified.put("개선 전 page=10 자동 커밋", this::legacy);
        CountingJdbcTemplate single = new CountingJdbcTemplate(dataSource, true);
        classified.put("단건 INSERT page=1000", () -> improved(single, 1_000, 1));
        for (int write : new int[]{10, 100, 500, 1_000}) {
            classified.put("쓰기 비교 page=1000 write=" + write, () -> improved(jdbc, 1_000, write));
        }
        for (int page : new int[]{10, 100, 500}) {
            classified.put("페이지 비교 page=%d write=500".formatted(page), () -> improved(jdbc, page, 500));
        }
        classified.put("조회만 엔티티 page=10", () -> readEntities(10));
        for (int page : new int[]{10, 100, 500, 1_000}) {
            classified.put("조회만 프로젝션 page=" + page, () -> readTitles(page));
        }
        measure("분류 가능한 도서만", classified);
    }

    private void measure(String data, Map<String, LongSupplier> targets) {
        targets.keySet().removeIf(name -> !ONLY.matcher(name).find());
        Map<String, List<Measurement>> results = new LinkedHashMap<>();
        Map<String, Long> books = new HashMap<>();
        String expected = null;

        for (int round = 0; round <= ROUNDS; round++) { // 0회차는 준비 실행
            for (Map.Entry<String, LongSupplier> target : targets.entrySet()) {
                jdbc.execute("TRUNCATE TABLE book_category"); // 매번 같은 초기 상태
                Measurement measurement = run(target.getValue(), books, target.getKey());
                if (!target.getKey().startsWith("조회만")) {
                    String checksum = jdbc.queryForObject(
                            "SELECT CONCAT(COUNT(*), ':', SUM(book_id * 31 + category_id)) FROM book_category", String.class);
                    expected = expected == null ? checksum : expected;
                    assertThat(checksum).as(target.getKey()).isEqualTo(expected); // 모든 방식의 저장 결과가 같아야 비교 가능
                }
                if (round > 0) {
                    results.computeIfAbsent(target.getKey(), key -> new ArrayList<>()).add(measurement);
                    System.out.printf(Locale.ROOT, "RAW|%s|%s|%d|%.0fms%n", data, target.getKey(), round, measurement.millis());
                }
            }
        }
        results.forEach((name, runs) -> {
            Measurement median = runs.stream().sorted(Comparator.comparingDouble(Measurement::millis))
                    .toList().get(runs.size() / 2);
            System.out.printf(Locale.ROOT,
                    "BENCH|books=%d|rewrite=%s|%s|%s|%.0fms|%.0f권/s|SELECT %d|INSERT문 %d|배치 %d|할당 %.0fMB%n",
                    books.get(name), REWRITE, data, name, median.millis(), books.get(name) * 1000 / median.millis(),
                    median.selects(), median.inserts(), median.batches(), median.allocatedMb());
        });
        System.out.printf("BENCH|%s|저장 결과(건수:체크섬)=%s%n", data, expected);
    }

    private Measurement run(LongSupplier target, Map<String, Long> books, String name) {
        System.gc();
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        Map<String, Long> before = status();
        CountingJdbcTemplate.executions = 0;
        long allocated = threads.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();
        books.put(name, target.getAsLong());
        double millis = (System.nanoTime() - start) / 1_000_000.0;
        allocated = threads.getCurrentThreadAllocatedBytes() - allocated;
        Map<String, Long> after = status();
        return new Measurement(millis, after.get("Com_select") - before.get("Com_select"),
                after.get("Com_insert") - before.get("Com_insert"), CountingJdbcTemplate.executions, allocated / 1048576.0);
    }

    // MySQL 서버가 실제로 받은 문장 수
    private Map<String, Long> status() {
        return jdbc.query("SHOW GLOBAL STATUS WHERE Variable_name IN ('Com_select', 'Com_insert')",
                        (rs, i) -> Map.entry(rs.getString(1), rs.getLong(2)))
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private long improved(JdbcTemplate jdbcTemplate, int pageSize, int writeBatchSize) {
        CategoryMigrationResult result = new CategoryMigrationService(
                bookRepository, categoryRepository, jdbcTemplate, transactionTemplate).migrate(pageSize, writeBatchSize);
        assertThat(result.failedMappings() + result.duplicateMappings()).isZero();
        return result.totalBooks();
    }

    private void recordLegacyFailure() {
        jdbc.execute("TRUNCATE TABLE book_category");
        try {
            legacy();
            System.out.println("BENCH|미분류 포함|개선 전|완료");
        } catch (NullPointerException e) {
            System.out.printf("BENCH|미분류 포함|개선 전|실패 %s|중단 시점까지 저장된 매핑 %d건%n", e.getMessage(),
                    jdbc.queryForObject("SELECT COUNT(*) FROM book_category", Long.class));
        }
    }

    // 개선 전 BookService.migrateCategories()의 조회와 저장을 그대로 옮긴 코드
    private long legacy() {
        Set<Integer> categoryIds = categoryRepository.findAll().stream().map(Category::getCategoryId).collect(Collectors.toSet());
        long total = 0;
        long lastId = 0;
        while (true) {
            List<Book> books = findEntities(lastId, 10);
            if (books.isEmpty()) {
                return total;
            }
            List<Object[]> batchArgs = new ArrayList<>();
            for (Book book : books) {
                Integer matchedId = CategoryMapper.findCategoryId(book.getTitle());
                if (matchedId != null && categoryIds.contains(matchedId)) {
                    batchArgs.add(new Object[]{book.getId(), matchedId});
                }
                int parentId = CategoryMapper.getParentId(matchedId); // 미분류면 NPE
                if (parentId != 0 && categoryIds.contains(parentId)) {
                    batchArgs.add(new Object[]{book.getId(), parentId});
                }
                lastId = book.getId();
            }
            total += books.size();
            jdbc.batchUpdate("INSERT INTO book_category (book_id, category_id) VALUES (?, ?)", new BatchPreparedStatementSetter() {
                @Override
                public void setValues(PreparedStatement ps, int i) throws SQLException {
                    ps.setLong(1, (Long) batchArgs.get(i)[0]);
                    ps.setInt(2, (Integer) batchArgs.get(i)[1]);
                }

                @Override
                public int getBatchSize() {
                    return batchArgs.size();
                }
            });
        }
    }

    private List<Book> findEntities(long lastId, int size) {
        return entityManager.createQuery("SELECT b FROM Book b WHERE b.id > :lastId "
                        + "AND NOT EXISTS (SELECT bc FROM BookCategory bc WHERE bc.book = b) ORDER BY b.id ASC", Book.class)
                .setParameter("lastId", lastId).setMaxResults(size).getResultList();
    }

    private long readEntities(int pageSize) {
        long total = 0;
        for (List<Book> page = findEntities(0, pageSize); !page.isEmpty();
             page = findEntities(page.getLast().getId(), pageSize)) {
            total += page.size();
        }
        return total;
    }

    private long readTitles(int pageSize) {
        PageRequest request = PageRequest.of(0, pageSize);
        long total = 0;
        for (List<BookTitle> page = bookRepository.findNextBatch(0L, request); !page.isEmpty();
             page = bookRepository.findNextBatch(page.getLast().id(), request)) {
            total += page.size();
        }
        return total;
    }

    private static List<Row> readCsv() throws Exception {
        List<Row> rows = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(CSV); CSVReader csv = new CSVReader(reader)) {
            csv.readNext(); // 헤더
            for (String[] line = csv.readNext(); line != null; line = csv.readNext()) {
                rows.add(new Row(line[3], line[10]));
            }
        }
        return rows;
    }

    private void insertBooks(List<Row> rows) {
        jdbc.execute("DELETE FROM book_category");
        jdbc.execute("DELETE FROM book");
        jdbc.execute("ALTER TABLE book AUTO_INCREMENT = 1");
        for (int from = 0; from < BOOKS; from += 1_000) {
            int start = from;
            transactionTemplate.executeWithoutResult(status -> {
                List<Object[]> args = new ArrayList<>();
                for (int i = start; i < Math.min(BOOKS, start + 1_000); i++) {
                    Row row = rows.get(i % rows.size());
                    args.add(new Object[]{i + 1, "isbn" + i, row.title(), row.content()});
                }
                jdbc.batchUpdate("INSERT INTO book (id, isbn13, title, price, content, published_date, review_count, "
                        + "average_rating, sales_volume) VALUES (?, ?, ?, 0, ?, '2025-01-01', 0, 0, 0)", args);
            });
        }
        jdbc.execute("ANALYZE TABLE book, book_category");
    }

    /** JDBC 배치 실행 횟수를 세고, single이면 배치 대신 한 건씩 실행한다. */
    private static class CountingJdbcTemplate extends JdbcTemplate {
        private static long executions;
        private final boolean single;

        CountingJdbcTemplate(DataSource dataSource, boolean single) {
            super(dataSource);
            this.single = single;
        }

        @Override
        public int[] batchUpdate(String sql, BatchPreparedStatementSetter setter) {
            executions++;
            return super.batchUpdate(sql, setter);
        }

        @Override
        public <T> int[][] batchUpdate(String sql, Collection<T> args, int batchSize,
                                       ParameterizedPreparedStatementSetter<T> setter) {
            if (single) {
                args.forEach(arg -> update(sql, ps -> setter.setValues(ps, arg)));
                return new int[0][];
            }
            int[][] result = super.batchUpdate(sql, args, batchSize, setter);
            executions += result.length;
            return result;
        }
    }
}
