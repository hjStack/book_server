package com.nhnacademy.book_server.dto;

/** 카테고리 분류에 필요한 컬럼만 조회하기 위한 프로젝션. */
public record BookTitle(Long id, String title) {
}
