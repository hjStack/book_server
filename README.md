# 📚 HIGH-FIVE | 온라인 도서 서비스

## 1. 프로젝트 소개

**HIGH-FIVE**는 다양한 도서 정보를 탐색하고 인기 도서와 베스트셀러를
확인할 수 있는 온라인 도서 서비스입니다.

- 개발 기간 : 2025.11 ~ 2026.01
- 개발 인원 : 7명
- 담당 역할 : 프론트엔드 / 도서 백엔드 개발
- 팀 저장소 : https://github.com/nhnacademy-be12-high-five

## 2. 기술 스택

| 구분 | 기술 스택 |
| --- | --- |
| Frontend | HTML, CSS, JavaScript, Thymeleaf |
| Backend | Java, Spring Boot, Spring Data JPA, JDBC |
| Database | MySQL, Redis |
| External API | 알라딘 Open API |
| Collaboration | Git, GitHub |

## 3. 주요 기여 내용

### Frontend

- Thymeleaf를 활용한 신간 도서 목록 및 상세 페이지 구현
- JavaScript Fetch API를 활용한 비동기 좋아요 기능 구현
- 관리자 도서 등록 화면 개발 및 검색 API 연동
- 사용자 인터랙션에 따른 동적 UI 상태 관리

### Backend

- 알라딘 Open API를 활용한 도서 정보 조회 및 데이터 가공
- 커서 기반 대용량 도서 데이터 조회 및 카테고리 매핑
- JdbcTemplate.batchUpdate()를 활용한 데이터 일괄 저장
- Redis Sorted Set을 활용한 도서 조회 데이터 집계
- 최근 7일간의 조회 데이터를 기반으로 주간 인기 도서 랭킹 구현

## 4. 관련 저장소

- [팀 GitHub](https://github.com/nhnacademy-be12-high-five)
- [Frontend Server](https://github.com/nhnacademy-be12-high-five/front_server)
- [Book Server](https://github.com/nhnacademy-be12-high-five/book_server)
