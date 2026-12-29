package com.nhnacademy.book_server.service.category;

import com.nhnacademy.book_server.dto.BookTitle;
import com.nhnacademy.book_server.dto.CategoryMigrationResult;
import com.nhnacademy.book_server.entity.BookCategory;
import com.nhnacademy.book_server.entity.Category;
import com.nhnacademy.book_server.mapper.CategoryMapper;
import com.nhnacademy.book_server.repository.BookRepository;
import com.nhnacademy.book_server.repository.CategoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 카테고리가 없는 도서를 제목으로 분류해 book_category에 일괄 저장한다. */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NOT_SUPPORTED) // 전체를 한 트랜잭션으로 묶지 않고 페이지마다 커밋
public class CategoryMigrationService {

    private static final int PAGE_SIZE = 1_000;
    private static final int WRITE_BATCH_SIZE = 500;
    private static final int MAX_SAVE_ATTEMPTS = 3;

    private static final String INSERT_SQL = "INSERT INTO book_category (book_id, category_id) VALUES (?, ?)";
    private static final String SELECT_EXISTING_SQL =
            "SELECT book_id, category_id FROM book_category WHERE book_id BETWEEN ? AND ?";

    private final BookRepository bookRepository;
    private final CategoryRepository categoryRepository;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    public CategoryMigrationResult migrate() {
        return migrate(PAGE_SIZE, WRITE_BATCH_SIZE);
    }

    /**
     * @param pageSize       한 번에 조회하는 도서 수이자 커밋(롤백) 단위
     * @param writeBatchSize JDBC 배치 한 번에 보내는 매핑 수
     */
    // synchronized는 같은 인스턴스의 중복 실행만 막는다. 인스턴스 간 중복은 book_category의 복합 PK가 막는다.
    public synchronized CategoryMigrationResult migrate(int pageSize, int writeBatchSize) {
        long startedAt = System.nanoTime();
        Set<Integer> categoryIds = categoryRepository.findAll().stream()
                .map(Category::getCategoryId)
                .collect(Collectors.toSet());
        log.info("카테고리 매핑 시작: categories={}, pageSize={}, writeBatchSize={}",
                categoryIds.size(), pageSize, writeBatchSize);

        long totalBooks = 0;
        long classifiedBooks = 0;
        long savedMappings = 0;
        long duplicateMappings = 0;
        long failedBooks = 0;
        long failedMappings = 0;
        long lastId = 0; // 커서: 마지막으로 조회한 도서 ID

        while (true) {
            List<BookTitle> books = bookRepository.findNextBatch(lastId, PageRequest.of(0, pageSize));
            if (books.isEmpty()) {
                break;
            }

            // 분류나 저장 결과와 상관없이 전진하므로 미분류 도서만 있어도 무한 반복하지 않음
            long firstId = books.getFirst().id();
            lastId = books.getLast().id();

            List<BookCategory.Pk> mappings = new ArrayList<>();
            int classified = 0;
            for (BookTitle book : books) {
                List<BookCategory.Pk> bookMappings = classify(book, categoryIds);
                if (!bookMappings.isEmpty()) {
                    classified++;
                    mappings.addAll(bookMappings);
                }
            }
            totalBooks += books.size();
            classifiedBooks += classified;

            if (!mappings.isEmpty()) {
                try {
                    int saved = save(mappings, writeBatchSize);
                    savedMappings += saved;
                    duplicateMappings += mappings.size() - saved;
                } catch (DataAccessException | TransactionException e) {
                    // 페이지 전체가 롤백되어 매핑이 없는 상태로 남으므로 다시 실행하면 처리됨
                    failedBooks += classified;
                    failedMappings += mappings.size();
                    log.error("카테고리 매핑 저장 실패 (롤백 후 계속): bookId={}~{}, mappings={}",
                            firstId, lastId, mappings.size(), e);
                }
            }
            log.info("카테고리 매핑 진행: bookId={}~{}, 도서={}권(분류 {}권), 누적 도서={}권, 누적 저장={}건",
                    firstId, lastId, books.size(), classified, totalBooks, savedMappings);
        }

        CategoryMigrationResult result = new CategoryMigrationResult(
                totalBooks, classifiedBooks, totalBooks - classifiedBooks,
                savedMappings, duplicateMappings, failedBooks, failedMappings,
                (System.nanoTime() - startedAt) / 1_000_000);
        log.info("카테고리 매핑 종료: {}, 초당 {}권", result, Math.round(result.booksPerSecond()));
        return result;
    }

    /** DB에 있는 소분류/대분류만 반환한다. 비어 있으면 미분류. */
    private List<BookCategory.Pk> classify(BookTitle book, Set<Integer> categoryIds) {
        Integer categoryId = CategoryMapper.findCategoryId(book.title());
        if (categoryId == null) {
            return List.of();
        }

        List<BookCategory.Pk> mappings = new ArrayList<>(2);
        if (categoryIds.contains(categoryId)) {
            mappings.add(new BookCategory.Pk(book.id(), categoryId));
        }
        int parentId = CategoryMapper.getParentId(categoryId);
        if (parentId != 0 && categoryIds.contains(parentId)) {
            mappings.add(new BookCategory.Pk(book.id(), parentId));
        }
        return mappings;
    }

    /**
     * 매핑을 한 트랜잭션으로 저장하고 실제로 저장한 건수를 반환한다.
     * 조회 후 저장 전에 다른 작업이 같은 매핑을 넣어 충돌하면, 롤백한 뒤 이미 있는 매핑을 빼고 다시 저장한다.
     */
    private int save(List<BookCategory.Pk> mappings, int writeBatchSize) {
        List<BookCategory.Pk> targets = mappings;
        for (int attempt = 1; ; attempt++) {
            try {
                insert(targets, writeBatchSize);
                return targets.size();
            } catch (DuplicateKeyException | ConcurrencyFailureException e) {
                if (attempt == MAX_SAVE_ATTEMPTS) {
                    throw e;
                }
                targets = excludeExisting(mappings);
            }
        }
    }

    private void insert(List<BookCategory.Pk> mappings, int writeBatchSize) {
        if (mappings.isEmpty()) {
            return;
        }
        transactionTemplate.executeWithoutResult(status ->
                jdbcTemplate.batchUpdate(INSERT_SQL, mappings, writeBatchSize, (ps, mapping) -> {
                    ps.setLong(1, mapping.getBookId());
                    ps.setInt(2, mapping.getCategoryId());
                }));
    }

    private List<BookCategory.Pk> excludeExisting(List<BookCategory.Pk> mappings) {
        Set<BookCategory.Pk> existing = new HashSet<>(jdbcTemplate.query(SELECT_EXISTING_SQL,
                (rs, rowNum) -> new BookCategory.Pk(rs.getLong("book_id"), rs.getInt("category_id")),
                mappings.getFirst().getBookId(), mappings.getLast().getBookId()));
        return mappings.stream().filter(mapping -> !existing.contains(mapping)).toList();
    }
}
