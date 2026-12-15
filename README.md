# AI 여행 캔버스 백엔드

Java 21, Spring Boot 4.2, MyBatis 4.1을 사용합니다.

## 기여 방법

브랜치, 커밋, 이슈 및 PR 작성 방법은 [기여 가이드](CONTRIBUTING.md)를 따릅니다.

## 패키지 구조

```text
com.travelcanvas.backend
├── config        Spring Security 등 프레임워크 설정
├── controller    HTTP 요청과 응답 처리
├── exception     애플리케이션 예외와 API 오류 응답
└── model
    ├── dao       MyBatis 매퍼와 데이터 접근
    ├── dto       요청·응답 데이터 구조
    └── service   가입 검증, 인증 등 비즈니스 처리
```

컨트롤러가 서비스를 호출하고, 서비스가 MyBatis 매퍼를 통해 DB를 사용합니다.
새 코드는 [백엔드 코딩 컨벤션](CONVENTIONS.md)의 패키지 책임과 작성 규칙을 따릅니다.

## 로컬 실행

Windows에서 `JAVA_HOME`에 JDK 21 경로를 지정합니다. 기본 `local` 프로필은 `127.0.0.1:8080`에서 실행되고, `127.0.0.1:3306/travel_canvas`의 MySQL 8에 `ssafy` 계정으로 연결합니다. `DB_URL`과 `DB_USERNAME`을 설정하면 기본값을 바꿀 수 있습니다.

첫 연결에서는 `ssafy`에 `travel_canvas` 생성 권한이 있으면 Connector/J가 데이터베이스를 만듭니다. 생성 권한이 제한된 환경에서는 관리자가 해당 데이터베이스를 준비합니다. Flyway가 앱 기동 시 테이블과 제약을 적용합니다. `Backend/`에서 아래 명령을 실행하고 비밀번호는 PowerShell 프롬프트에 입력합니다.

```powershell
$password = Read-Host '로컬 MySQL ssafy 비밀번호' -AsSecureString
$env:DB_PASSWORD = [System.Net.NetworkCredential]::new('', $password).Password
try {
    .\mvnw.cmd spring-boot:run
} finally {
    $env:DB_PASSWORD = $null
    $password.Dispose()
}
```

`/actuator/health`에서 기동 상태를 확인할 수 있습니다. `mvnw.cmd clean verify`는 별도 설정 없이 실행되며 자동 테스트의 `test-db` 프로필에서 H2를 사용합니다.

MySQL 8을 쓰려면 애플리케이션용 빈 DB를 만들고 `SPRING_PROFILES_ACTIVE=mysql`, `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`를 환경 변수로 설정합니다. Flyway가 기동 시 스키마를 적용합니다. HTTPS 배포에서는 `SESSION_COOKIE_SECURE=true`를 설정합니다.

## Swagger UI

Swagger를 띄우려면 위 PowerShell 명령의 `try` 블록 안에 있는 실행 줄을 아래 명령으로 바꿉니다. `local,swagger` 프로필도 위와 같은 MySQL에 연결합니다.

```powershell
.\mvnw.cmd spring-boot:run '-Dspring-boot.run.profiles=local,swagger' '-Dspring-boot.run.arguments=--server.port=8081'
```

[Swagger UI](http://127.0.0.1:8081/swagger-ui.html)에서 `GET /api/v1/auth/csrf`를 실행합니다. 응답의 `token`을 상단 **Authorize**의 `csrfToken` 값에 넣으면 가입·로그인·로그아웃을 호출할 수 있습니다. 로그인과 로그아웃 뒤에는 토큰을 다시 발급받고 **Authorize**의 값을 교체합니다. [OpenAPI JSON](http://127.0.0.1:8081/v3/api-docs)

## 일반 회원 API

프런트와 백엔드 API는 같은 출처로 연결합니다. 개발 중에는 Vite에서 `/api`를 `http://127.0.0.1:8080`으로 프록시할 수 있습니다.

| 요청 | 성공 응답 |
| --- | --- |
| `GET /api/v1/auth/csrf` | `200` · `{ "headerName": "X-CSRF-TOKEN", "token": "..." }` |
| `POST /api/v1/auth/register` | `201` · JSON 필드 `loginId`, `password`, `nickname` |
| `POST /api/v1/auth/login` | `204` · `application/x-www-form-urlencoded` 필드 `loginId`, `password` |
| `POST /api/v1/logout` | `204` · 현재 세션 종료 |

먼저 CSRF를 조회한 뒤 세션 쿠키를 유지하고, 받은 `headerName`과 `token`을 가입·로그인·로그아웃 요청의 헤더에 넣습니다. 로그인과 로그아웃 직후에는 CSRF를 다시 조회합니다. 가입 성공 후에는 로그인 요청을 별도로 보냅니다.

가입 오류는 `code`, `message`와 필드 오류일 경우 `field`를 반환합니다. `409 ERR_LOGIN_ID_TAKEN`은 중복 아이디, `401 ERR_INVALID_CREDENTIALS`는 로그인 실패, `403 ERR_CSRF_INVALID`는 토큰 재발급이 필요한 경우입니다.

## 내 정보와 탈퇴

| 요청 | 입력과 결과 |
| --- | --- |
| `GET /api/v1/me` | `200`으로 본인 가입 정보와 온보딩 상태를 반환합니다. |
| `PATCH /api/v1/me` | JSON `{ "nickname": "제주친구" }`을 보내면 `200`으로 갱신된 내 정보를 반환합니다. 앞뒤 공백을 제거한 뒤 1~20자가 아니면 `400 ERR_INVALID_NICKNAME`을 반환합니다. |
| `DELETE /api/v1/me` | 일반 계정은 JSON의 `currentPassword`에 현재 비밀번호를 넣습니다. 누락·불일치 또는 UTF-8 기준 72바이트 초과 시 `400 ERR_INVALID_CURRENT_PASSWORD`를 반환합니다. 카카오 계정은 본문 없이 요청합니다. 성공하면 `204`를 반환합니다. |

수정과 탈퇴에는 로그인 후 발급한 CSRF 토큰이 필요합니다. 닉네임 확인 전인 카카오 계정에는 `403 ERR_ONBOARDING_REQUIRED`를 반환합니다. 탈퇴 시 비밀번호 해시를 지우고 계정을 비활성화합니다. 기존 아이디와 카카오 식별자로는 다시 가입하거나 로그인할 수 없습니다.

단일 서버에서 로그아웃은 현재 세션만, 탈퇴는 DB 커밋 후 해당 계정의 전체 세션과 연결된 WebSocket을 종료합니다. 보드 STOMP 엔드포인트를 만들 때 `AccountSocketConfig` 빈을 `registry.addEndpoint("/ws").addInterceptors(accountSockets)`로 연결합니다. 현재 테스트 전용 엔드포인트에서 연결 종료를 검증합니다. 실제 보드 구독에는 CONNECT의 CSRF 검증과 보드별 권한 확인도 필요합니다.

## 보드 스크린샷 API

Flyway V2가 `board`와 `member`를 만듭니다. 두 API 모두 온보딩을 마친 로그인 계정이 해당 보드의 `member`에 등록돼 있어야 합니다. 보드 생성·초대 기능에서는 생성자와 참여자 모두 이 테이블에 추가합니다.

| 요청 | 입력과 결과 |
| --- | --- |
| `POST /api/v1/boards/{boardId}/images` | 로그인 후 발급받은 CSRF 헤더와 함께 `multipart/form-data`의 필수 필드 `file`에 한 장만 보냅니다. 누락·빈 파일·여러 파일은 저장 없이 `400 ERR_IMAGE_INVALID`로 거부합니다. 성공하면 `201`과 `imageId`, `imageUrl`을 반환합니다. |
| `GET /api/v1/images/{imageId}` | 응답의 `imageUrl`을 그대로 사용합니다. 매번 보드 참여 여부를 확인하고 원본을 `200`과 `Cache-Control: no-store`로 반환합니다. |

PNG·JPEG·WebP 파일은 5MB(5,242,880바이트)까지 허용합니다. 파일명과 전송 헤더에 관계없이 실제 내용을 확인합니다. 압축 해제 시 메모리 사용량을 제한하기 위해 첫 프레임이 3,200만 픽셀을 넘으면 디코딩 전에 거부합니다. 잘못된 파일은 `400 ERR_IMAGE_INVALID`, 비회원 접근은 `403 ERR_BOARD_FORBIDDEN`, 없는 보드·이미지는 `404 ERR_NOT_FOUND`, 저장소 오류는 `500 ERR_IMAGE_STORAGE`를 반환합니다.

기본 저장 위치는 사용자 홈의 `.travel-canvas/images`입니다. 변경할 때는 `IMAGE_STORAGE_DIR`에 앱만 읽고 쓸 수 있는 디렉터리 경로를 지정합니다. 정적 파일 공개 경로나 Git 저장소 밖에 두고, 서버를 재시작할 때도 같은 경로를 사용합니다. 카드 저장 시 보드와 이미지의 소속을 확인한 뒤 `card.image_path`에는 `imageId`만 기록합니다.

## 카카오 설정

`local,kakao` 프로필은 `KAKAO_CLIENT_ID`와 `KAKAO_CLIENT_SECRET`을 환경 변수에서 읽습니다. Swagger도 열려면 `local,swagger,kakao`를 사용합니다. 카카오 개발자 앱에서 카카오 로그인을 켜고, REST API 키의 클라이언트 시크릿과 `profile_nickname` 동의 항목을 설정합니다. 브라우저가 사용하는 주소의 `/login/oauth2/code/kakao`를 리다이렉트 URI로 등록합니다. [카카오 로그인 설정](https://developers.kakao.com/docs/latest/ko/kakaologin/prerequisite)

1. 프런트는 브라우저를 `GET /oauth2/authorization/kakao`로 이동시킵니다. 같은 출처에서 개발할 때는 `/api`, `/oauth2`, `/login/oauth2`를 백엔드로 프록시합니다.
2. `GET /login/oauth2/code/kakao`가 성공하면 앱의 `/login`으로 돌아옵니다. 카카오가 거절했거나 콜백에 실패하면 `/login?error=oauth`로 이동합니다.
3. 프런트는 `GET /api/v1/me`에서 로그인 방식, 닉네임, `onboarded`를 확인합니다. 첫 카카오 로그인에서 받은 닉네임은 기본값으로 표시할 수 있습니다. 닉네임이 없는 경우 빈 문자열을 반환합니다.
4. `onboarded`가 `false`이면 CSRF 토큰을 새로 받고 `POST /api/v1/me/onboarding`에 `{ "nickname": "제주친구" }`를 보냅니다. 가입 완료 응답을 받은 뒤 보드 화면 또는 같은 탭에 보관한 내부 초대 경로로 이동합니다.

닉네임 확인 전에는 보호 API가 `403 ERR_ONBOARDING_REQUIRED`를 반환합니다. 카카오 토큰은 콜백에서 사용자 정보를 가져올 때 사용하고, 앱 세션에는 내부 사용자 식별자를 사용합니다.

탈퇴 후 [카카오 연결 해제](https://developers.kakao.com/docs/ko/kakaologin/rest-api#unlink)를 요청하려면 서버 환경 변수 `KAKAO_ADMIN_KEY`에 서비스 앱 어드민 키를 설정합니다. 프런트에는 전달하지 않습니다. 키가 없거나 외부 요청이 실패하면 실패 사실만 기록하며 앱 탈퇴와 접근 차단은 유지됩니다.
