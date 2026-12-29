# 📚 HIGH-FIVE | 온라인 도서 서비스

## 1. 프로젝트 소개

**HIGH-FIVE**는 사용자가 다양한 도서를 탐색하고 구매할 수 있는 온라인 서점입니다.

알라딘 Open API를 활용한 도서 정보 조회와 사용자 조회 데이터를 기반으로
인기 도서 랭킹을 제공하며, 도서 탐색부터 주문 및 결제까지 지원합니다.

- **개발 기간** : 2025.11 ~ 2026.01
- **참여 인원** : 7명
- **프로젝트 유형** : NHN Academy 팀 프로젝트
- **담당 역할** : 프론트엔드 / 도서 백엔드 개발

## 2. 기술 스택

| 구분 | 기술 스택 |
| --- | --- |
| Frontend | HTML, CSS, JavaScript, Thymeleaf |
| Backend | Java, Spring Boot, Spring Data JPA, JDBC |
| Database | MySQL, Redis |
| External API | 알라딘 Open API |
| Collaboration | Git, GitHub |

## 3. 개인 기여 영역

| 구분 | 담당 기능 |
| --- | --- |
| Frontend | 메인 페이지 신간 목록 및 도서 상세 페이지 |
| Frontend | 도서 좋아요 및 관리자 도서 등록 화면 |
| Backend | 도서 정보 조회 및 외부 API 연동 |
| Backend | 주간 인기 도서 랭킹 시스템 |
| Data Processing | 도서 자동 분류 및 카테고리 매핑 |
| Data Processing | 대용량 도서 데이터 배치 처리 |

## 4. 주요 기여 코드

### Frontend

- [신간 도서 목록 및 상세 페이지 연결](https://github.com/nhnacademy-be12-high-five/front_server/commit/8fdbbc755712e9bd12662267fef2e2b83f27680a)
- [도서 상세 페이지 좋아요 기능](https://github.com/nhnacademy-be12-high-five/front_server/commit/d66f91f0442b23873a5b03f8eda4a8a295fd5a54)
- [관리자 도서 등록 및 ISBN 검색](https://github.com/nhnacademy-be12-high-five/front_server/commit/82c4cc633439aaedd50a82554c9b1abd1af2ce12)

### Backend

- [도서 서비스 및 인기 도서 랭킹](./src/main/java/com/nhnacademy/book_server/service/BookService.java)
- [도서 카테고리 자동 분류](./src/main/java/com/nhnacademy/book_server/mapper/CategoryMapper.java)
- [도서 조회 및 데이터 접근](./src/main/java/com/nhnacademy/book_server/repository/BookRepository.java)

## 5. 개인 리팩토링

팀 프로젝트 종료 후 기존 구현의 성능과 안정성을 개선하기 위해
개인 Fork 저장소에서 추가 리팩토링을 진행했습니다.

### 주요 개선 영역

- Redis 캐싱 전략 및 랭킹 조회 성능 개선
- Cache Stampede 방지를 위한 동시성 제어
- 사용자별 조회수 중복 집계 문제 개선
- Redis 장애 상황에서의 서비스 가용성 개선
- 단위 테스트 및 통합 테스트를 통한 데이터 정합성 검증

## 6. 관련 저장소

| Repository | Description |
| --- | --- |
| [HIGH-FIVE](https://github.com/nhnacademy-be12-high-five) | 팀 프로젝트 공식 GitHub |
| [Front Server](https://github.com/nhnacademy-be12-high-five/front_server) | 프론트엔드 서버 |
| [Book Server](https://github.com/nhnacademy-be12-high-five/book_server) | 도서 도메인 서버 |
| [Personal Fork](https://github.com/hjStack/book_server) | 개인 리팩토링 저장소 |
