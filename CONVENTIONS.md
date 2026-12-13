# 백엔드 코딩 컨벤션

`Backend/`에 적용합니다. API 필드, 상태 코드, DB 모델과 기능별 정책은 프로젝트 명세를 따릅니다.

## MVC 패키지와 의존 방향

| 패키지 | 넣을 코드 |
| --- | --- |
| `config` | Spring Security, MVC, OpenAPI 등 프레임워크 설정과 빈 등록, Spring Security 인증 어댑터 |
| `controller` | REST 경로, 요청 역직렬화, 성공 상태와 응답 반환 |
| `exception` | 도메인 예외, 오류 응답 타입, HTTP 상태로 변환하는 `@RestControllerAdvice` |
| `model.dao` | MyBatis 매퍼 인터페이스와 매퍼에만 쓰이는 조회 결과 타입 |
| `model.dto` | HTTP 요청·응답 타입. 기능 단위로 `auth`, `board` 같은 하위 패키지 사용 |
| `model.service` | 유스케이스, 도메인 검증, 상태 전이, 트랜잭션 |

- 호출 방향을 `controller → service → dao`로 유지합니다. Spring Security의 로그인 필터와 같은 프레임워크 진입점은 서비스를 통해 업무 규칙을 적용합니다.
- 필수 의존성은 생성자로 주입하고 `final` 필드에 둡니다. 구현 교체가 실제로 필요한 경계에 인터페이스를 둡니다. MyBatis 매퍼 인터페이스는 라이브러리 규약을 따릅니다.
- 여러 쓰기가 하나의 유스케이스를 구성하면 서비스 메서드에서 트랜잭션 경계를 잡습니다. 실패나 재시도에도 지켜야 할 고유성은 DB 제약으로 보장합니다.

## Java 스타일과 이름

- `.editorconfig` 기준으로 UTF-8, 공백 4칸, Java 한 줄 120자를 사용합니다. 긴 인자 목록과 메서드 체인은 읽는 순서가 분명한 위치에서 줄을 나눕니다.
- 패키지는 소문자, 클래스와 레코드는 `UpperCamelCase`, 메서드·변수는 `lowerCamelCase`, 상수는 `UPPER_SNAKE_CASE`를 사용합니다.
- 역할이 드러나는 이름을 씁니다. 예를 들어 `AuthController`, `AuthService`, `UserAccountMapper`, `RegisterRequest`, `CsrfResponse`를 사용합니다. 메서드는 `register`, `findActiveLocalCredentials`처럼 행동을 나타냅니다.
- `final` 의존성을 필드에 대입하기만 하는 생성자는 Lombok의 `@RequiredArgsConstructor`로 생성합니다. 초기화나 검증이 필요한 생성자는 직접 작성합니다.
- HTTP 요청·응답 DTO는 불변 `record`를 우선하고 Lombok `@Builder`를 적용합니다. 애플리케이션 코드와 테스트에서 DTO를 만들 때는 `builder()`로 필드 이름을 명시합니다. 요청 JSON은 Jackson의 레코드 매핑을 사용합니다.
- import는 사용하는 타입을 명시하고, `var`는 우변으로 타입을 바로 알 수 있는 지역 변수에 사용합니다.
- 핵심 메서드에는 역할이나 호출자가 알아야 할 동작을 한 줄로 설명하는 한글 주석을 둡니다. 중요한 분기에는 보안, 동시성, 상태 전이 등 그 조건이 필요한 이유를 적습니다. 이름이나 애너테이션으로 의미가 잘 드러나는 부분은 설명을 중복하지 않습니다.
- 한 변경에서 관련 파일을 중심으로 포맷을 맞춥니다.

## HTTP와 데이터베이스

- REST 경로는 `/api/v1` 아래에서 기존 명세의 경로를 따릅니다. JSON 필드는 `lowerCamelCase`로 작성합니다. 필드 오류는 `code`, `message`, 필요한 경우 `field`를 반환하고, 조건에 맞는 HTTP 상태를 보냅니다.
- 세션·CSRF·인가 처리는 Spring Security를 사용합니다. 예제에는 합성 데이터를 사용합니다. 로그에 비밀번호, 해시, 세션 식별자, CSRF 토큰과 외부 키를 남기지 않습니다. 민감한 필드가 있는 DTO와 빌더는 문자열 표현에서 해당 값을 제외합니다.
- MyBatis 매퍼 인터페이스는 `model.dao`에 두고, SQL과 결과 매핑은 `src/main/resources/mapper/` 아래의 같은 이름을 가진 XML에 둡니다. Java 매퍼에는 `@Mapper`, 메서드 선언, 필요한 `@Param`, 조회 결과 타입을 둡니다.
- XML의 `namespace`는 인터페이스의 전체 이름, 각 쿼리의 `id`는 인터페이스 메서드 이름과 맞춥니다. 예를 들어 `UserAccountMapper.java`와 `mapper/UserAccountMapper.xml`을 한 쌍으로 관리합니다.
- 테이블과 컬럼은 `snake_case`로 작성합니다. SQL에는 필요한 컬럼을 명시하고 입력값은 MyBatis `#{...}`로 바인딩합니다.
- 스키마 변경은 `src/main/resources/db/migration/`에 다음 버전의 `V<n>__<설명>.sql`을 추가합니다. 팀에서 적용한 마이그레이션은 새 버전으로 수정합니다.

## 테스트와 문서

- 테스트 패키지는 검증 대상의 배치를 따릅니다. 로직은 JUnit 단위 테스트로, MVC 라우팅·Spring Security·DB 통합은 필요한 범위의 통합 테스트로 확인합니다. 정상 경로와 변경이 영향을 주는 실패 경계를 검증합니다.
- API를 바꾸면 바뀐 요청 형식, 성공 상태와 오류를 OpenAPI에도 반영합니다. Spring Security 필터 경로는 `SwaggerConfig`의 OpenAPI 사용자 정의를 사용합니다.
- 공유 전 `mvnw.cmd clean verify`로 확인합니다. 외부 연동을 쓰는 자동 테스트에는 모의 응답과 합성 데이터를 사용합니다.
