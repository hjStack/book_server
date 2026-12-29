package com.nhnacademy.book_server.listener;

import com.nhnacademy.book_server.dto.event.BookChangedEvent;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class BookCacheEventListener {

    // 커밋 전에 비우면 다른 요청이 변경 전 데이터를 다시 캐싱할 수 있으므로 커밋 후에 무효화
    // 출판일 변경은 목록 구성과 순서를 모두 바꿀 수 있어 size별 캐시를 전부 비운다
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @CacheEvict(value = "newBooks", allEntries = true)
    public void evictNewBooks(BookChangedEvent event) {
        // 캐시 무효화는 @CacheEvict가 처리
    }
}
