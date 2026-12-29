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
| Collaboration | Git, GitHub |

## 3. 개인 기여 영역

| 구분 | 담당 기능 | 구현 방식 |
|---|---|---|
| Frontend | 신간 목록 및 상세 페이지 | Thymeleaf 기반 동적 렌더링 |
| Frontend | 도서 좋아요 | Fetch API 기반 비동기 상태 변경 |
| Backend | 인기 도서 랭킹 | Redis Sorted Set 기반 조회수 집계 |
| Backend | 도서 자동 분류 | 키워드 사전 및 분류 우선순위 적용 |
| Backend | 대용량 데이터 처리 | 커서 기반 조회 및 JDBC Batch Update |


## 4. 개인 리팩토링

팀 프로젝트 종료 후 기존 구현의 성능과 안정성을 개선하기 위해
개인 Fork 저장소에서 추가 리팩토링을 진행했습니다.

### 주요 개선 영역

- Redis 캐싱 전략 및 랭킹 조회 성능 개선
- Cache Stampede 방지를 위한 동시성 제어
- 사용자별 조회수 중복 집계 문제 개선
- Redis 장애 상황에서의 서비스 가용성 개선
- 출판일 기준 신간 조회와 캐시 무효화 개선
- 카테고리 매핑 배치의 처리 속도와 안정성 개선
- 단위 테스트 및 통합 테스트를 통한 데이터 정합성 검증

### 결과 요약

| 작업 | 개선 전 | 개선 후 | 변경 내역 |
| --- | ---: | ---: | --- |
| 인기 도서 API 처리량 (동시 요청 50) | 155 req/s | **1,000 req/s** | [비교](https://github.com/hjStack/book_server/compare/f88f61369d0c0502421e4fe318b57d0cddc2884d...refactor/redis-book-ranking) |
| 카테고리 매핑 배치 (도서 10,000권) | 2,170ms | **225ms** | [비교](https://github.com/hjStack/book_server/compare/f88f61369d0c0502421e4fe318b57d0cddc2884d...refactor/category-mapping-batch) |
| 신간 목록 기준 | 등록 순서 (ID) | **이번 달 출판일** | [비교](https://github.com/hjStack/book_server/compare/f88f61369d0c0502421e4fe318b57d0cddc2884d...refactor/new-book-query) |

세 작업은 모두 `dev`에 병합되어 있습니다. 측정 환경과 조건은 아래 각 항목에 있습니다.

### Redis 인기 도서 랭킹 리팩토링

| 문제 | 개선 |
| --- | --- |
| 조회할 때마다 7일치 랭킹을 `ZUNIONSTORE`로 다시 합산 | 합산 결과를 10분간 재사용하고, 만료된 경우에만 재집계 |
| 캐시 만료 시 동시 요청이 모두 재집계할 수 있음 | `WATCH` + `MULTI/EXEC`로 한 요청만 집계 |
| 중복 조회 키가 도서 단위라 하루에 한 명만 집계 | 회원·도서·날짜 단위로 중복 확인 (비회원은 집계 제외) |
| 중복 확인과 점수 증가가 분리되어 부분 실패 가능 | Lua 스크립트로 원자적 처리 |
| Redis 장애 시 도서 상세 조회도 실패 | 집계 실패는 로그만 남기고 상세 정보는 DB에서 응답 |

주간 랭킹은 최대 10분 전의 집계 결과일 수 있습니다.

#### 랭킹 성능 측정 결과

**인기 도서 API** (`GET /api/books/popular?size=10`, 3회 측정의 중앙값)

| 동시 요청 | 구분 | 처리량 (req/s) | p50 | p95 |
| ---: | --- | ---: | ---: | ---: |
| 1 | 개선 전 | 72 | 13.4ms | 17.4ms |
| 1 | 개선 후 | 169 | 5.8ms | 7.4ms |
| 50 | 개선 전 | 155 | 341.2ms | 405.9ms |
| 50 | **개선 후** | **1,000** | **49.1ms** | **82.9ms** |

**랭킹 ID 조회만 비교** (HTTP·도서 정보 조회 제외, 동시 요청 50, 3회 측정의 중앙값)

| 방식 | 처리량 (req/s) | p50 | p95 |
| --- | ---: | ---: | ---: |
| MySQL 조회 로그 집계 | 40 | 1,426.7ms | 2,570.0ms |
| MySQL 일별 집계 테이블 | 226 | 218.4ms | 431.0ms |
| Redis 개선 전 (매번 합산) | 180 | 286.0ms | 304.6ms |
| **Redis 개선 후 (캐시 적중)** | **88,294** | **0.51ms** | **0.93ms** |

- 측정 환경: Apple M3 Pro, Java 21, Docker (`redis:7-alpine`, `mysql:8.0`), 2026-12-30
- 데이터: 도서 10,000권, 하루 조회 100,000건 × 7일
- 개선 후 수치는 랭킹 캐시가 있는 상태에서 측정했습니다.
- 부하 생성기와 서버, DB를 한 장비에서 실행했으므로 절대값보다 같은 조건의 전후 비교로 봐야 합니다.

#### 랭킹 측정 재현 방법

Java 21, Maven, Docker가 필요합니다. Redis와 MySQL은 Testcontainers가 자동으로 실행합니다.

```bash
git clone https://github.com/hjStack/book_server.git
cd book_server

mvn verify                                  # 단위 테스트 + 통합 테스트
mvn test -Dtest=PopularBooksApiBenchmark    # 인기 도서 API (개선 후)
mvn test -Dtest=BookRankingBenchmark        # 랭킹 조회 방식별 비교
```

결과는 콘솔의 `BENCH|`로 시작하는 줄에 출력됩니다. 개선 전 API는 리팩토링 전 커밋에 벤치마크 파일만 복사해 측정합니다.

```bash
B=src/test/java/com/nhnacademy/book_server/service/PopularBooksApiBenchmark.java
git worktree add --detach ../book_server-before f88f613
cp pom.xml ../book_server-before/ && cp $B ../book_server-before/$B
cd ../book_server-before && mvn test -Dtest=PopularBooksApiBenchmark
```

### 카테고리 매핑 배치 리팩토링

| 문제 | 개선 |
| --- | --- |
| 분류되지 않는 도서를 만나면 `NullPointerException`으로 중단 | 미분류로 집계하고 끝까지 처리 |
| 도서 엔티티 전체를 10권씩 조회 | ID와 제목만 1,000권씩 커서 방식으로 조회 |
| 10권마다 나누어 저장 | 1,000권 단위로 커밋하고 500건씩 배치 저장 |
| 저장에 실패하면 로그만 남고 결과를 알 수 없음 | 페이지 단위로 롤백하고 실패·중복 건수를 결과로 반환 |
| `brain`의 `ai`처럼 단어 일부가 일치해 오분류 | 영문은 단어 단위로 비교하고 확인된 오분류 단어를 제외 |

#### 배치 성능 측정 결과

분류 가능한 도서 10,000권, 저장된 매핑 17,967건, 3회 측정의 중앙값입니다.

| 방식 | 소요 시간 | 처리량 (권/s) | INSERT문 |
| --- | ---: | ---: | ---: |
| 개선 전 (10권씩 조회·저장) | 2,170ms | 4,607 | 1,000 |
| 한 건씩 INSERT (1,000권 조회) | 3,151ms | 3,173 | 17,967 |
| **개선 후 (1,000권 조회, 500건 저장)** | **225ms** | **44,477** | **40** |

- 측정 환경은 랭킹과 같으며 `rewriteBatchedStatements=true`로 측정했습니다.
- 모든 방식의 저장 결과가 같은지 건수와 체크섬으로 확인합니다.
- 개선 전 코드는 미분류 도서가 있으면 중단되므로, 비교에는 분류 가능한 도서만 사용했습니다.

```bash
mvn test -Dtest=CategoryMigrationBenchmark    # Docker 필요
```

### 이달의 신간 조회 리팩토링

| 문제 | 개선 |
| --- | --- |
| 출판일과 상관없이 마지막에 등록된 5권을 반환 | 이번 달 1일부터 오늘까지 출판된 도서를 최신순으로 반환 |
| `size` 파라미터를 무시 | 요청한 개수만큼 조회 (최대 100, 1 미만은 400 응답) |
| 도서가 바뀌어도 최대 하루 동안 이전 목록 노출 | 등록·수정·삭제가 커밋된 뒤 캐시 무효화 |
| 날짜가 바뀌어도 같은 캐시 키 사용 | 날짜와 `size`를 캐시 키에 포함 |

날짜는 서버 타임존과 관계없이 한국 시간을 기준으로 계산합니다.

## 5. 관련 저장소

| Repository | Description |
| --- | --- |
| [HIGH-FIVE](https://github.com/nhnacademy-be12-high-five) | 팀 프로젝트 공식 GitHub |
| [Front Server](https://github.com/nhnacademy-be12-high-five/front_server) | 프론트엔드 서버 |
| [Book Server](https://github.com/nhnacademy-be12-high-five/book_server) | 도서 도메인 서버 |
| [Personal Fork](https://github.com/hjStack/book_server) | 개인 리팩토링 저장소 |
