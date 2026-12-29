package com.nhnacademy.book_server.dto.event;

// 도서 등록/수정/삭제 시 발행
public record BookChangedEvent(Long bookId) {
}
