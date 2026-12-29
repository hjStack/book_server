package com.nhnacademy.book_server.service.Category;

import com.nhnacademy.book_server.dto.BookTitle;
import com.nhnacademy.book_server.dto.CategoryMigrationResult;
import com.nhnacademy.book_server.entity.BookCategory.Pk;
import com.nhnacademy.book_server.entity.Category;
import com.nhnacademy.book_server.repository.BookRepository;
import com.nhnacademy.book_server.repository.CategoryRepository;
import com.nhnacademy.book_server.service.category.CategoryMigrationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Timeout(10) // 커서가 전진하지 않으면 무한 반복하므로 실패로 처리
class CategoryMigrationServiceTest {

    private static final String JAVA = "자바의 정석";  // 10 + 부모 3
    private static final String NOVEL = "단편 소설집"; // 8 + 부모 1
    private static final String COMPUTER = "컴퓨터 구조"; // 대분류 3만
    private static final String UNKNOWN = "키워드 없는 제목";

    @Mock private BookRepository bookRepository;
    @Mock private CategoryRepository categoryRepository;
    @Mock private JdbcTemplate jdbcTemplate;
    @Mock private PlatformTransactionManager transactionManager;

    private CategoryMigrationService service;
    private final List<Pk> saved = new ArrayList<>();

    @BeforeEach
    void setUp() {
        service = new CategoryMigrationService(bookRepository, categoryRepository, jdbcTemplate,
                new TransactionTemplate(transactionManager));
        givenCategories(IntStream.rangeClosed(1, 14).toArray());
        when(jdbcTemplate.batchUpdate(anyString(), anyList(), anyInt(), any())).thenAnswer(invocation -> {
            saved.addAll(invocation.getArgument(1));
            return new int[0][];
        });
    }

    @Test
    @DisplayName("모든 도서가 분류되면 소분류와 대분류를 함께 저장하고 도서 수와 매핑 수를 구분해 집계")
    void allClassified() {
        givenBooks(JAVA, NOVEL, COMPUTER);

        CategoryMigrationResult result = service.migrate(10, 100);

        assertThat(saved).containsExactly(pk(1, 10), pk(1, 3), pk(2, 8), pk(2, 1), pk(3, 3));
        assertResult(result, 3, 3, 0, 5, 0, 0, 0);
    }

    @Test
    @DisplayName("미분류 도서가 섞여 있어도 중단하지 않고 분류된 도서만 저장")
    void mixed() {
        givenBooks(UNKNOWN, JAVA, null, "", "  ", NOVEL);

        CategoryMigrationResult result = service.migrate(10, 100);

        assertThat(saved).extracting(Pk::getBookId).containsExactly(2L, 2L, 6L, 6L);
        assertResult(result, 6, 2, 4, 4, 0, 0, 0);
    }

    @Test
    @DisplayName("모든 도서가 미분류여도 커서가 전진해 종료하고 저장은 호출하지 않음")
    void allUnclassified() {
        givenBooks(UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN);

        CategoryMigrationResult result = service.migrate(2, 100);

        verify(jdbcTemplate, never()).batchUpdate(anyString(), anyList(), anyInt(), any());
        verifyCursors(0, 2, 4, 5);
        assertResult(result, 5, 0, 5, 0, 0, 0, 0);
    }

    @Test
    @DisplayName("대상 도서가 없으면 0건으로 종료")
    void noBooks() {
        givenBooks();

        assertResult(service.migrate(), 0, 0, 0, 0, 0, 0, 0);
        verifyCursors(0);
    }

    @Test
    @DisplayName("기본 페이지 크기보다 도서가 적어도 저장")
    void lessThanPageSize() {
        givenBooks(JAVA);

        assertResult(service.migrate(), 1, 1, 0, 2, 0, 0, 0);
    }

    @Test
    @DisplayName("여러 페이지를 처리할 때 커서는 마지막 도서 ID로 이동하고 도서를 빠뜨리거나 반복하지 않음")
    void movesCursor() {
        givenBooks(JAVA, UNKNOWN, NOVEL, JAVA, COMPUTER);

        CategoryMigrationResult result = service.migrate(2, 100);

        verifyCursors(0, 2, 4, 5);
        verify(transactionManager, times(3)).commit(any()); // 페이지마다 커밋
        assertThat(saved).extracting(Pk::getBookId).containsExactly(1L, 1L, 3L, 3L, 4L, 4L, 5L);
        assertResult(result, 5, 4, 1, 7, 0, 0, 0);
    }

    @Test
    @DisplayName("마지막 도서가 미분류여도 커서가 그 도서를 지나감")
    void lastBookUnclassified() {
        givenBooks(JAVA, UNKNOWN);

        assertResult(service.migrate(2, 100), 2, 1, 1, 2, 0, 0, 0);
        verifyCursors(0, 2);
    }

    @Test
    @DisplayName("DB에 없는 카테고리에는 매핑하지 않고, 저장할 카테고리가 없으면 미분류로 집계")
    void skipsMissingCategories() {
        givenCategories(10, 1); // 10의 부모 3, 부모 1의 자식 8이 없음
        givenBooks(JAVA, NOVEL, COMPUTER);

        CategoryMigrationResult result = service.migrate(10, 100);

        assertThat(saved).containsExactly(pk(1, 10), pk(2, 1));
        assertResult(result, 3, 2, 1, 2, 0, 0, 0);
    }

    @Test
    @DisplayName("다른 작업이 먼저 저장한 매핑은 제외하고 다시 저장하며 중복으로 집계")
    void excludesDuplicates() {
        givenBooks(JAVA, NOVEL);
        givenSaveFailsOnce(new DuplicateKeyException("duplicate"));
        givenExisting(pk(1, 10), pk(1, 3));

        CategoryMigrationResult result = service.migrate(10, 100);

        verify(transactionManager).rollback(any());
        assertThat(saved).containsExactly(pk(2, 8), pk(2, 1));
        assertResult(result, 2, 2, 0, 2, 2, 0, 0);
    }

    @Test
    @DisplayName("충돌이 계속되면 무한히 재시도하지 않고 실패로 집계")
    void stopsRetrying() {
        givenBooks(JAVA);
        when(jdbcTemplate.batchUpdate(anyString(), anyList(), anyInt(), any()))
                .thenThrow(new DuplicateKeyException("duplicate"));
        givenExisting();

        assertResult(service.migrate(10, 100), 1, 1, 0, 0, 0, 1, 2);
        verify(jdbcTemplate, times(3)).batchUpdate(anyString(), anyList(), anyInt(), any());
    }

    @Test
    @DisplayName("한 페이지 저장이 실패하면 그 페이지만 롤백하고 다음 페이지를 계속 처리")
    void continuesAfterFailure() {
        givenBooks(JAVA, UNKNOWN, NOVEL);
        givenSaveFailsOnce(new DataIntegrityViolationException("fk"));

        CategoryMigrationResult result = service.migrate(2, 100);

        verify(transactionManager).rollback(any());
        verify(transactionManager).commit(any());
        assertThat(saved).containsExactly(pk(3, 8), pk(3, 1));
        assertResult(result, 3, 2, 1, 2, 0, 1, 2);
    }

    @Test
    @DisplayName("도서 조회가 실패하면 건너뛰지 않고 예외를 전달")
    void propagatesReadFailure() {
        when(bookRepository.findNextBatch(anyLong(), any())).thenThrow(new DataAccessResourceFailureException("db down"));

        assertThatThrownBy(() -> service.migrate()).isInstanceOf(DataAccessResourceFailureException.class);
    }

    private void givenCategories(int... ids) {
        when(categoryRepository.findAll()).thenReturn(
                Arrays.stream(ids).mapToObj(id -> new Category(id, "category" + id, 0, 1)).toList());
    }

    /** 순서대로 ID 1, 2, 3...을 부여하고, 실제 쿼리처럼 커서 이후의 도서를 페이지 크기만큼 반환한다. */
    private void givenBooks(String... titles) {
        when(bookRepository.findNextBatch(anyLong(), any())).thenAnswer(invocation -> {
            long lastId = invocation.getArgument(0);
            int size = invocation.<Pageable>getArgument(1).getPageSize();
            return IntStream.range(0, titles.length)
                    .mapToObj(i -> new BookTitle(i + 1L, titles[i]))
                    .filter(book -> book.id() > lastId)
                    .limit(size)
                    .toList();
        });
    }

    private void givenSaveFailsOnce(RuntimeException exception) {
        when(jdbcTemplate.batchUpdate(anyString(), anyList(), anyInt(), any()))
                .thenThrow(exception)
                .thenAnswer(invocation -> {
                    saved.addAll(invocation.getArgument(1));
                    return new int[0][];
                });
    }

    private void givenExisting(Pk... existing) {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(), any())).thenReturn(List.of(existing));
    }

    private void verifyCursors(long... lastIds) {
        var order = inOrder(bookRepository);
        for (long lastId : lastIds) {
            order.verify(bookRepository).findNextBatch(eq(lastId), any());
        }
        verify(bookRepository, times(lastIds.length)).findNextBatch(anyLong(), any());
    }

    private static Pk pk(long bookId, int categoryId) {
        return new Pk(bookId, categoryId);
    }

    private static void assertResult(CategoryMigrationResult result, long total, long classified, long unclassified,
                                     long saved, long duplicate, long failedBooks, long failedMappings) {
        assertThat(result).usingRecursiveComparison().ignoringFields("elapsedMillis").isEqualTo(
                new CategoryMigrationResult(total, classified, unclassified, saved, duplicate,
                        failedBooks, failedMappings, 0));
    }
}
