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

## 시연용 개발자 계정과 dev01 보드

로컬과 배포 환경에서 동일하게 동작합니다. 웹 서버를 처음 준비할 때 다음 값을 서버 환경에 설정합니다.
비밀번호는 배포 환경의 비밀 변수 또는 Git에서 제외된 로컬 `.env`에만 넣습니다.

| 환경 변수 | 설정 |
| --- | --- |
| `DEMO_ENABLED` | `true`일 때만 웹 서버가 시연 계정 생성을 시도합니다. 기본값은 `false`입니다. |
| `DEMO_LOGIN_ID` | 기본값은 `example_dev`입니다. 아직 사용하지 않은 영문·숫자·밑줄 4~20자로 변경할 수 있습니다. |
| `DEMO_PASSWORD` | 기본값이 없습니다. 시연 전용으로 생성한 고유한 비밀번호를 사용합니다. 공백만 있는 값은 허용하지 않으며 12자 이상, UTF-8 기준 72바이트 이하입니다. |

1. 서버를 기동하고 일반 로그인으로 접속합니다. 내 보드에 **제주시 유적과 바닷길**과 벤치마크 메뉴가 보이는지 확인합니다.
2. 보드에는 [dev01](eval/datasets/dev/dev01.json)의 여행 기간, 활동 시간, 숙소와 카드 12장이 들어 있습니다. 첫 줄 다섯 장을 선택하면 같은 후보로 조건 분석을 시연할 수 있습니다. 다섯 번째 카드는 위치가 없습니다. 생성된 보드는 일반 회원 보드(`REAL_USER`)로 취급합니다. 시연자가 바꾼 내용은 평가 입력에 반영되지 않습니다.
3. 생성이 끝나면 `DEMO_ENABLED`를 끄고 서버 환경에서 초기 비밀번호를 제거해도 DB의 계정과 보드는 유지됩니다. 이 설정을 꺼도 기존 개발자 권한은 유지됩니다. 시연 종료 후에는 필요에 따라 [개발자 권한](#권한과-api)을 회수합니다.

기존 아이디가 있으면 탈퇴·권한 회수 여부와 관계없이 건너뜁니다. 재시작으로 비밀번호가 교체되거나 삭제한 보드와 카드가 복원되지 않습니다. 아이디를 바꾸고 다시 활성화하면 별도 개발자 계정이 생깁니다.

준비 과정에서 외부 API를 호출하지 않습니다. JAR에 포함한 장소 목록에서 필요한 숙소 한 곳과 방문지 네 곳만 찾아 부족한 항목을 추가합니다. 기존 장소는 그대로 둡니다. 설정 오류 또는 비활성 장소 등으로 준비에 실패하면 계정과 보드를 남기지 않고 서버는 계속 실행합니다. 시작 로그에서 시연 준비 오류를 확인하고 원인을 해결한 뒤 재시작합니다.

최초 생성 시 [시연 사진 12장](src/main/resources/demo/dev01/CREDITS.md)을 카드 번호에 맞춰 일반 업로드와 동일하게 저장합니다. 배포 환경에서는 DB와 함께 `IMAGE_STORAGE_DIR`도 영속 볼륨으로 유지합니다. 기존 보드에는 사진을 덮어쓰지 않습니다. 사진이 없는 이전 시연 계정을 유지하면서 새 보드를 확인하려면 사용하지 않은 `DEMO_LOGIN_ID`로 별도 계정을 준비할 수 있습니다.

## TourAPI 제주 장소 적재

[한국관광공사 국문 관광정보 서비스](https://www.data.go.kr/data/15101578/openapi.do)에서 발급받은 인증키를
`TOURAPI_SERVICE_KEY` 환경 변수 또는 Git에서 제외된 `Backend/.env`에 설정합니다.
평소 서버 기동 시에는 호출하지 않습니다. `Backend/`에서 다음 명령을 실행하면 현재 연결된 DB에
제주 숙박·음식점·관광지를 유형당 3곳 적재합니다.

```bash
./mvnw spring-boot:run '-Dspring-boot.run.arguments=--spring.main.web-application-type=none --travel-canvas.tour-api.import-enabled=true'
```

필요하면 같은 실행 인자에 `--travel-canvas.tour-api.places-per-type=10`을 추가합니다(1~50).
같은 TourAPI 콘텐츠 ID를 다시 가져오면 기존 장소를 갱신하고, 보드와 카드가 참조하는 장소 ID를 유지합니다.
표본을 조회할 때는 소개정보의 운영시간·휴무 원문을 저장하고, 이미 적재한 운영시간 JSON은 유지합니다.

### 평가용 제주 장소 150곳

[고정 장소 목록](eval/datasets/jeju-places.json)은 2026-12-19 TourAPI 국문 관광정보에서 수집한 관광지·음식점·카페
각 50곳입니다. `externalId`는 TourAPI `contentId`이며, 주소·좌표·신분류 코드·운영시간 및 휴무 원문을 함께 보관합니다.
음식점과 카페는 관광 타입 39에서 신분류로 나눴습니다. `FD030100`과 `FD05` 계열은 카페·디저트,
그 외 `FD01`~`FD04` 계열은 음식점입니다.

관광지는 제주시 도심·공항, 동부, 서부, 남부, 중산간·한라산에 10곳씩 선정했습니다.
음식점과 카페는 제주시 도심·공항과 남부에서 각각 13곳, 동부와 서부에서 각각 12곳을 골랐습니다. 추자면은 제외했습니다.
운영시간 원문을 대조해 121곳에 요일별 운영 구간을 기록했습니다. 요일의 빈 배열은 확인된 휴무이며,
준비시간은 영업 구간을 나눠 반영합니다. 자정까지 개방하는 구간은 당일 분 단위 입력의 마지막 시각인
`23:59`로 저장합니다. 입장 마감·마지막 주문 안내는 원문에 보관합니다.
원문에서 주간 운영시간을 확정하기 어려운 29곳은 빈 객체로 기록했습니다. 시설별·계절별 시간, 월별·명절 휴무,
출입 통제나 문의만 안내된 경우, 시간 오기와 휴무 정보 누락이 여기에 해당합니다.

```bash
./mvnw spring-boot:run '-Dspring-boot.run.arguments=--spring.main.web-application-type=none --travel-canvas.tour-api.import-enabled=true --travel-canvas.tour-api.dataset-file=eval/datasets/jeju-places.json'
```

`Backend/`에서 위 명령을 실행합니다. 저장된 장소 목록을 사용하므로 재실행에는 TourAPI 키가 필요하지 않습니다.
고정 목록의 운영시간은 기존 `place.opening_hours_json`에 반영합니다. 기본 시간 `09:00–18:00`은
미확인 날짜를 일정 계산에 넣을 때 적용합니다.

### 보드 출발·복귀용 제주 숙소 50곳

[고정 숙소 목록](eval/datasets/jeju-lodgings.json)은 TourAPI의 제주 숙박 유형(`contentTypeId=32`)에서
제주시 도심·공항 13곳, 동부 12곳, 서부 12곳, 남부 13곳을 선정한 목록입니다.
기존 표본 숙소 3곳의 `contentId`도 포함합니다. 숙소의 체크인·체크아웃 시간은 방문 운영시간으로 저장하지 않습니다.

```bash
./mvnw spring-boot:run '-Dspring-boot.run.arguments=--spring.main.web-application-type=none --travel-canvas.tour-api.import-enabled=true --travel-canvas.tour-api.dataset-file=eval/datasets/jeju-lodgings.json'
```

평가용 장소 150곳과 이 숙소 목록을 모두 적재하면 해당 고정 목록은 총 200곳입니다.
숙소 목록의 재적재에도 TourAPI 키가 필요 없으며, 이미 등록한 숙소는 기존 `place_id`를 유지합니다.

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
| `POST /api/v1/auth/register` | `201` · JSON 필드 `loginId`, `password`. 기존 클라이언트가 `nickname`도 보내면 가입 시 확정 |
| `POST /api/v1/auth/login` | `204` · `application/x-www-form-urlencoded` 필드 `loginId`, `password` |
| `POST /api/v1/logout` | `204` · 현재 세션 종료 |

먼저 CSRF를 조회한 뒤 세션 쿠키를 유지하고, 받은 `headerName`과 `token`을 가입·로그인·로그아웃 요청의 헤더에 넣습니다. 로그인과 로그아웃 직후에는 CSRF를 다시 조회합니다. 가입 성공 후에는 로그인 요청을 별도로 보냅니다.

가입 오류는 `code`, `message`와 필드 오류일 경우 `field`를 반환합니다. `409 ERR_LOGIN_ID_TAKEN`은 중복 아이디, `401 ERR_INVALID_CREDENTIALS`는 로그인 실패, `403 ERR_CSRF_INVALID`는 토큰 재발급이 필요한 경우입니다.

## 내 정보와 탈퇴

| 요청 | 입력과 결과 |
| --- | --- |
| `GET /api/v1/me` | `200`으로 본인 가입 정보, 계정 생성 시 배정된 `profileColor`(0~5)와 온보딩 상태를 반환합니다. |
| `PATCH /api/v1/me` | JSON `{ "nickname": "제주친구" }`을 보내면 `200`으로 갱신된 내 정보를 반환합니다. 앞뒤 공백을 제거한 뒤 1~20자가 아니면 `400 ERR_INVALID_NICKNAME`을 반환합니다. |
| `DELETE /api/v1/me` | 일반 계정은 JSON의 `currentPassword`에 현재 비밀번호를 넣습니다. 누락·불일치 또는 UTF-8 기준 72바이트 초과 시 `400 ERR_INVALID_CURRENT_PASSWORD`를 반환합니다. 카카오 계정은 본문 없이 요청합니다. 성공하면 `204`를 반환합니다. |

수정과 탈퇴에는 로그인 후 발급한 CSRF 토큰이 필요합니다. 닉네임 확인 전인 계정에는 `403 ERR_ONBOARDING_REQUIRED`를 반환합니다. 탈퇴 시 비밀번호 해시를 지우고 계정을 비활성화합니다. 기존 아이디와 카카오 식별자로는 다시 가입하거나 로그인할 수 없습니다.

단일 서버에서 로그아웃은 현재 세션과 연결된 WebSocket을 종료합니다. 탈퇴는 DB 커밋 후 해당 계정의 전체 세션과 WebSocket을 종료합니다.

## 보드 WebSocket 구독

1. 로그인과 온보딩 후 같은 출처의 `/ws`에서 WebSocket 연결을 엽니다.
2. 로그인 뒤 `GET /api/v1/auth/csrf`에서 받은 `headerName`과 `token`을 STOMP `CONNECT` 헤더에 넣습니다.
3. `/topic/boards/{boardId}`를 구독합니다. 서버가 보드를 확인하고 현재 계정이 멤버인 경우 구독을 허용합니다.

HTTP 연결 단계에서 미인증은 `401`, 온보딩을 마치지 않았거나 다른 출처에서 연결하면 `403`을 받습니다. WebSocket 전환 뒤 STOMP `CONNECT`나 `SUBSCRIBE`가 거부되면 서버가 `ERROR` 프레임을 보내고 연결을 닫습니다. 카드 변경 요청에는 기존 HTTP API를 사용합니다.

활성 보드의 멤버는 `/app/boards/{boardId}/cursor`로 보드 좌표 `{"x":120,"y":80}`를 보낼 수 있습니다. 두 좌표가 모두 null이면 커서가 사라집니다. 서버는 세션으로 멤버를 식별해 해당 보드 토픽에 `CURSOR_MOVED`와 `boardId`, `memberId`, `x`, `y`를 발행합니다. 커서 이동은 저장하지 않습니다.

카드 변경이 DB에 커밋되면 해당 보드의 구독자에게 아래 형식의 STOMP `MESSAGE`를 보냅니다.
생성은 `CARD_CREATED`, 좌표 필드만 보낸 수정은 `CARD_MOVED`, 카드 정보 필드를 포함한 수정은 `CARD_UPDATED`입니다.
카드 정보와 좌표를 함께 수정하면 `CARD_UPDATED` 한 건에 저장된 좌표도 담깁니다.

```json
{
  "type": "CARD_MOVED",
  "boardId": 12,
  "card": {
    "cardId": 102, "authorMemberId": 1, "category": "관광지", "nameDesc": null,
    "imageUrl": null, "placeId": null, "posX": 706, "posY": 176, "version": 2
  }
}
```

`card`는 HTTP 저장 응답과 같은 형식입니다. 수신한 카드의 버전이 현재 버전보다 높을 때 반영하고,
연결이 끊겼다가 돌아오면 보드 상세를 다시 조회합니다.

보드와 소속 카드의 비활성화가 커밋되면 해당 보드의 기존 구독자에게 `{type: "BOARD_DELETED", boardId}`를
보냅니다. 각 보드 멤버의 내 보드 목록에도 `/topic/users/{userId}/boards`로 같은 메시지를 보냅니다.
내 보드 목록의 주제는 해당 계정만 구독할 수 있습니다. 이벤트를 놓친 경우 내 보드 목록을 다시 조회하거나
보드 상세 재조회에서 `404 ERR_NOT_FOUND`를 받습니다.

새 멤버 입장이 커밋되면 같은 주제로 `{type: "MEMBER_JOINED", boardId, member}`를 보냅니다.
`member`에는 보드 상세와 같은 `memberId`, `nickname`, `role`이 들어갑니다. 이미 참여한 멤버의 입장 요청에는 이벤트를 보내지 않습니다.

## 여행 보드 API

온보딩을 마친 계정이 서버 세션으로 요청합니다. 생성 요청에는 로그인 후 발급받은 CSRF 토큰을 사용합니다.

| 요청 | 입력과 결과 |
| --- | --- |
| `POST /api/v1/boards` | `title`, `startDate`, `endDate`, `dayStart`, `dayEnd`를 보내면 `201`로 `boardId`, `inviteToken`을 반환합니다. 생성자를 첫 멤버로 함께 등록하고 상세 조회 주소를 `Location`에 넣습니다. |
| `GET /api/v1/me/boards` | 참여한 보드를 최근 수정순으로 반환합니다. 응답의 `items`에는 `boardId`, `title`, `startDate`, `endDate`, `role`(`CREATOR` 또는 `MEMBER`), `memberCount`, `confirmed`, `updatedAt`이 들어갑니다. 참여한 보드가 없으면 빈 배열을 반환합니다. |
| `GET /api/v1/boards/{boardId}` | 보드 정보, 현재 요청자의 `myMemberId`, 멤버의 표시 이름과 역할, 활성 카드의 내용·위치·버전을 반환합니다. 이미지가 있는 카드에는 조회용 `imageUrl`이 포함됩니다. |

```json
{
  "title": "우리 셋 제주 여행",
  "startDate": "2027-01-15",
  "endDate": "2027-01-17",
  "dayStart": "09:00",
  "dayEnd": "18:00",
  "lodgingPlaceId": null
}
```

보드 이름은 앞뒤 공백을 뺀 뒤 1~40자입니다. 당일 여행은 허용하며, 하루 활동 종료 시간은 시작 시간보다 뒤여야 합니다. 선택 사항인 `lodgingPlaceId`에는 활성 장소 ID를 지정할 수 있습니다. 입력 오류는 `400 ERR_INVALID_TRIP`, 비회원의 상세 조회는 `403 ERR_BOARD_FORBIDDEN`, 없는 보드의 상세 조회는 `404 ERR_NOT_FOUND`를 반환합니다.

Flyway V4는 기존 보드의 수정 시각을 생성 시각으로 채웁니다. 목록의 멤버 수에는 활성 계정만 셉니다. 상세 조회는 기존 카드의 작성자를 표시할 수 있도록 탈퇴 회원을 `탈퇴한 사용자`로 반환합니다. 보드에 확정한 일정이 하나라도 있으면 `confirmed`가 `true`입니다.

## 여행 보드 삭제 API

`DELETE /api/v1/boards/{boardId}`는 온보딩을 마친 생성자가 CSRF 헤더와 함께 본문 없이 요청합니다.
성공하면 본문 없이 `204`를 반환합니다. 생성자 권한이 없으면 `403 ERR_BOARD_FORBIDDEN`, 보드가 없거나
이미 비활성화됐으면 `404 ERR_NOT_FOUND`를 반환합니다.

Flyway V9가 `board.deactivated_at`을 추가합니다. 삭제 시 보드와 소속 활성 카드를 한 트랜잭션에서
같은 시각으로 비활성화하고 해당 카드의 버전을 올립니다. 기존 카드·멤버·이미지·후보·조건·정리·일정 기록을
보존합니다. 비활성 보드는 목록에서 제외되며 상세 조회, 초대 조회·입장, 이미지 접근과 새 WebSocket 구독이 차단됩니다.

## 보드 초대 조회·입장 API

| 요청 | 입력과 결과 |
| --- | --- |
| `GET /api/v1/invites/{inviteToken}` | 로그인 없이 조회할 수 있습니다. `200`과 `boardId`, `title`, `startDate`, `endDate`, `creatorNickname`, `alreadyMember`를 반환합니다. 참여 여부는 현재 세션으로 확인합니다. |
| `GET /api/v1/boards/{boardId}/invite` | 보드 멤버에게 현재 공유할 수 있는 `inviteToken`을 반환합니다. 비멤버는 `403 ERR_BOARD_FORBIDDEN`을 받습니다. |
| `POST /api/v1/invites/{inviteToken}/members` | 온보딩을 마친 계정이 CSRF 헤더와 함께 본문 없이 요청합니다. `boardId`, `memberId`, `role`을 반환합니다. 처음 입장하면 `201`과 보드 상세의 `Location` 헤더를 받고 이미 참여했다면 같은 멤버십으로 `200`을 받습니다. |

초대 코드는 기본 만료 시각 없이 발급됩니다. 만료 시각이 설정된 링크는 그 시각부터 거부합니다.
형식이 잘못됐거나 존재하지 않거나 만료된 초대는 `404 ERR_INVITE_NOT_FOUND`입니다.
Flyway V8은 V7으로 지정한 고정 만료 시각과 DB 기본값을 해제합니다.
입장한 멤버는 같은 세션으로 보드 상세를 열고 해당 보드의 WebSocket 주제를 구독할 수 있습니다.

## 보드 카드 생성 API

`POST /api/v1/boards/{boardId}/cards`는 온보딩을 마친 보드 멤버가 CSRF 헤더와 함께 요청합니다.

```json
{ "category": "관광지" }
```

카테고리는 `관광지`, `음식·카페`, `체험`, `쇼핑`, `숙소`, `기타` 중 하나입니다. 선택 항목은
`nameDesc`(최대 500자), `placeId`(활성 장소), `imageId`(같은 보드에 업로드한 이미지), 정수 좌표
`posX`와 `posY`입니다. 좌표를 생략하면 각각 0으로 저장합니다.

성공하면 `201`과 보드 상세의 `cards` 항목과 같은 형식의 카드가 반환됩니다. 응답의 `authorMemberId`는
요청한 계정의 보드 멤버 ID이며, 새 카드의 `version`은 0입니다. 카테고리 오류에는
`400 ERR_CATEGORY_REQUIRED`, 다른 입력 오류에는 `400 ERR_INVALID_CARD`를 반환합니다.

## 보드 카드 수정·이동 API

`PATCH /api/v1/cards/{cardId}`는 온보딩을 마친 해당 보드 멤버가 CSRF 헤더와 함께 요청합니다.
보드 상세에서 받은 현재 `version`과 수정할 필드를 하나 이상 보냅니다.

```json
{ "version": 0, "category": "음식·카페", "nameDesc": "성산 카페", "placeId": 731 }
```

좌표만 이동할 때는 `{ "version": 1, "posX": -120, "posY": 75 }`를 보냅니다. `category`, `nameDesc`,
`imageId`, `placeId`, `posX`, `posY`를 각각 수정할 수 있고, 생략한 필드는 그대로 유지됩니다.
`nameDesc`, `imageId`, `placeId`는 `null`을 보내 지울 수 있습니다.

성공하면 `200`과 버전이 1 증가한 카드를 반환합니다. 같은 값은 보드 상세에서도 조회됩니다.
장소를 연결한 카드는 생성·수정·보드 상세 응답에서 `placeId`, `placeName`, `placeAddress`, `openingHours`를
함께 반환합니다. 장소 검색의 각 항목도 같은 `openingHours`를 담습니다. 이 객체에는 원문(`raw`)과
미확인 여부(`unverified`)가 있으며, 미확인 장소에는 `defaultStart`와 `defaultEnd`가 포함됩니다.
버전이 다르면 `409 ERR_CARD_VERSION`이 반환되므로 최신 카드를 조회한 뒤 다시 요청합니다.
다른 보드의 카드에는 `403 ERR_BOARD_FORBIDDEN`, 없거나 비활성화된 카드에는 `404 ERR_NOT_FOUND`를 반환합니다.
카테고리 오류에는 `400 ERR_CATEGORY_REQUIRED`, 다른 입력 오류에는 `400 ERR_INVALID_CARD`를 반환합니다.

## 보드 카드 삭제 API

`DELETE /api/v1/cards/{cardId}`는 온보딩을 마친 보드 멤버가 CSRF 헤더와 함께 요청합니다.
성공하면 본문 없이 `204`를 반환합니다. 삭제한 카드는 보드 상세와 정리 미리보기, 새 후보 선택에서 제외됩니다.
기존 후보 묶음과 조건, 일정 초안, 확정 일정은 유지합니다. 없거나 이미 비활성화된 카드는
`404 ERR_NOT_FOUND`로 응답합니다.

## 보드 스크린샷 API

Flyway V2가 `board`와 `member`를 만듭니다. 두 API 모두 온보딩을 마친 로그인 계정이 해당 보드의 `member`에 등록돼 있어야 합니다. 보드 생성·초대 기능에서는 생성자와 참여자 모두 이 테이블에 추가합니다.

| 요청 | 입력과 결과 |
| --- | --- |
| `POST /api/v1/boards/{boardId}/images` | 로그인 후 발급받은 CSRF 헤더와 함께 `multipart/form-data`의 필수 필드 `file`에 한 장만 보냅니다. 누락·빈 파일·여러 파일은 저장 없이 `400 ERR_IMAGE_INVALID`로 거부합니다. 성공하면 `201`과 `imageId`, `imageUrl`을 반환합니다. |
| `GET /api/v1/images/{imageId}` | 응답의 `imageUrl`을 그대로 사용합니다. 매번 보드 참여 여부를 확인하고 원본을 `200`과 `Cache-Control: no-store`로 반환합니다. |

PNG·JPEG·WebP 파일은 5MB(5,242,880바이트)까지 허용합니다. 파일명과 전송 헤더에 관계없이 실제 내용을 확인합니다. 압축 해제 시 메모리 사용량을 제한하기 위해 첫 프레임이 3,200만 픽셀을 넘으면 디코딩 전에 거부합니다. 잘못된 파일은 `400 ERR_IMAGE_INVALID`, 비회원 접근은 `403 ERR_BOARD_FORBIDDEN`, 없는 보드·이미지는 `404 ERR_NOT_FOUND`, 저장소 오류는 `500 ERR_IMAGE_STORAGE`를 반환합니다.

기본 저장 위치는 사용자 홈의 `.travel-canvas/images`입니다. 변경할 때는 `IMAGE_STORAGE_DIR`에 앱만 읽고 쓸 수 있는 디렉터리 경로를 지정합니다. 정적 파일 공개 경로나 Git 저장소 밖에 두고, 서버를 재시작할 때도 같은 경로를 사용합니다. 카드 저장 시 보드와 이미지의 소속을 확인한 뒤 `card.image_path`에는 `imageId`만 기록합니다.

## AI 제공자 선택과 비용 상한 (F14)

카드 정리와 일정 조건 해석은 서버를 시작할 때 같은 제공자를 선택합니다. GMS는 `/v1/responses`, OpenAI 직접 호출은 `/v1/chat/completions`를 사용합니다. 서버 환경 변수 또는 Git에서 제외한 `Backend/.env`를 사용합니다. 파일을 사용할 때는 `Backend`에서 서버를 실행합니다.

| `AI_PROVIDER` | 호출 경로 및 모델 | 필요한 키 | 앱에서 관리하는 누적 상한 |
| --- | --- | --- | --- |
| `GMS` | [SSAFY GMS](https://gms.ssafy.io/web/guide/gpt-6-luna) · `gpt-6-luna` | `GMS_API_KEY` | `GMS_BUDGET_CREDITS` 기본 25,000크레딧 |
| `OPENAI` | OpenAI 직접 호출 · `gpt-6.2-sol` | `OPENAI_API_KEY` | `AI_BUDGET_USD` 기본 15달러 |

1. [.env.example](.env.example)은 GMS를 선택하고 유료 호출을 꺼 둡니다. 기존 서버에서 `AI_PROVIDER`를 생략하면 OPENAI를 유지합니다. 알 수 없는 제공자 값은 시작 시 거절합니다.
2. 실제 호출이 필요할 때 선택한 키만 설정하고 `AI_PAID_CALLS_ENABLED=true`로 변경한 뒤 재시작합니다. 스위치가 꺼져 있거나 선택한 키가 비어 있으면 외부 호출과 비용 예약을 생략합니다. 키 누락·예산 초과·호출 실패 시 다른 제공자로 자동 전환하지 않습니다.
3. [V11](src/main/resources/db/migration/V11__separate_gms_credits.sql)은 기존 장부를 OPENAI로 보존합니다. 단일 서버에서 정리와 해석의 진행 중인 예약액과 누적 금액을 같은 제공자끼리 합산합니다. 사용량이 불명확하면 예약액을 유지합니다. GMS는 입력·출력 1천 토큰당 각각 1·5크레딧, OpenAI는 100만 토큰당 각각 2·10달러를 적용합니다. 팀의 다른 앱에서 사용한 크레딧은 [GMS 사용 현황](https://gms.ssafy.io/web/student/usage)에서 따로 확인합니다.

정리는 모델이 필요한 카드를 10장씩 나눠 요청당 최대 3묶음을 동시에 처리합니다. 각 묶음의 응답을 10초까지 기다리고, 한 묶음이라도 실패하면 전체에 규칙만 적용합니다. 조건 해석은 방문 순서를 읽을 수 있도록 위치가 지정된 후보를 한 번에 보내고 시도당 30초까지 기다립니다. 각 호출은 별도로 비용을 예약하고 기록합니다.

자동 테스트는 `test-db` 프로필에서 외부 모델을 등록하지 않습니다. 로컬 HTTP 모의 서버로 인증 헤더, 요청 경로, 모델과 응답 스키마를 확인합니다.

## AI 정리 미리보기 (F07)

온보딩을 마친 보드 멤버가 로그인 세션과 CSRF 헤더를 포함해 `POST /api/v1/boards/{boardId}/arrangements`로 JSON `{"axis":"REGION"}` 또는 `{"axis":"THEME"}`를 보냅니다. 활성 카드가 없으면 `400 ERR_NO_CARDS`, 기준이 없거나 잘못됐으면 `400 ERR_INVALID_AXIS`를 반환합니다.

- 성공하면 `201`과 함께 `arrangementId`, `status=PREVIEW`, `axis`, `mode`, 묶음별 카드 수(`groups`), 카드별 분류·근거와 이동 전후 좌표(`items`)를 반환합니다. 두 축을 모두 분류하고 선택한 축으로만 묶습니다. 미분류는 마지막에 둡니다.
- 권역과 테마를 전환할 때는 `{"axis":"THEME","sourceArrangementId":12}`처럼 직전 미리보기 ID를 함께 보낼 수 있습니다. 같은 보드에서 본인이 만든 미적용 AI 미리보기이고 축이 다르며 카드 목록·버전, 모델과 프롬프트가 일치하면 분류를 재사용합니다. 배치와 미리보기 ID는 매번 새로 만듭니다. ID를 생략하거나 조건이 맞지 않으면 다시 분류합니다.
- 기본 규칙은 연결된 장소의 주소·이름과 관광 분류를 사용합니다. 장소가 없으면 카테고리로 확정 가능한 테마만 정합니다.
- AI 보완 단계는 이름·설명이 있는 카드에서 장소가 없으면 권역을, 규칙이 테마를 정하지 못했으면 테마를 요청합니다. 서버는 카드 ID, 요청한 축, 중복, 허용 목록과 원문 인용을 검사합니다. 인용문을 잘못 해석한 배정은 미리보기에서 확인할 수 있습니다. 이미지와 계정 정보는 모델에 보내지 않습니다.
- `RULE_ONLY`의 `reason`은 모델 판정 대상 없음(`NO_MODEL_NEEDED`), 유료 호출 해제·키 누락(`AI_DISABLED`), 예산 부족(`BUDGET_BLOCKED`), 호출 실패·시간 초과(`MODEL_FAILED`), 응답 형식 오류(`INVALID_OUTPUT`)를 구분합니다. 모델이 필요 없거나 비활성 상태면 비용을 예약하지 않습니다.
- V15는 전환 사유를 `arrangement.fallback_reason`에 저장합니다. 예산 차단이나 모델 실패 후에도 같은 카드·모델·프롬프트로 축만 바꾸면 규칙 결과와 사유를 유지합니다. 모델 호출이나 응답 검증에 실패한 뒤 사용자가 직접 다시 시도할 때는 `sourceArrangementId`를 보내지 않습니다.

Flyway V3가 공용 `place`, `card`와 `arrangement`, `arrangement_item`, `ai_call_log`를 생성합니다. `BoardLayout`이 임시 3열 배치를 계산합니다. 미리보기에는 요청자 사용자 ID와 카드별 기존 좌표·버전을 보관합니다. 카드 이동과 공동 편집 알림은 별도 적용 단계(F08)에서 처리합니다.

[제주 분류 기준](eval/standards/jeju-arrangement.json)과 [프롬프트·응답 형식](src/main/resources/prompts/)을 함께 패키징합니다. 분류 기준에는 [한국관광공사 국문 관광정보 서비스](https://www.data.go.kr/data/15101578/openapi.do)의 신분류 코드를 사용합니다. 테스트는 고정 응답과 로컬 모의 서버를 사용합니다.

## AI 정리 적용 (F08)

미리보기를 요청한 보드 멤버가 세션과 CSRF 헤더를 포함해 `POST /api/v1/arrangements/{arrangementId}/apply`를
본문 없이 호출합니다. 성공하면 `200`과 `arrangementId`, `status=APPLIED`, `movedCount`, `skippedCount`,
`skippedCardIds`를 반환합니다. 삭제되었거나 미리보기와 카드 버전이 다른 카드는 건너뜁니다.

남은 카드 좌표와 버전, 정리 상태를 한 트랜잭션에서 저장합니다. 이동한 카드가 있으면 커밋 후
`/topic/boards/{boardId}`에 `CARDS_MOVED` 이벤트를 한 번 발행합니다. 이벤트에는
`boardId`, `arrangementId`, `byMemberId`와 카드별 `cardId`, `x`, `y`, `version`이 들어 있습니다.
이미 처리한 미리보기는 `409 ERR_ARRANGEMENT_STALE`을 반환합니다.

## 후보 묶음과 조건 해석 (F10·F11)

Flyway V5가 후보와 조건 테이블을 만들고 V6가 조건 버전과 수정 이력 보관 시각을 추가합니다. 요청에는 보드 멤버의 로그인 세션과 CSRF 헤더가 필요합니다.

| 순서 | 요청 | 확인할 결과 |
| --- | --- | --- |
| 1 | `POST /api/v1/boards/{boardId}/candidate-sets`에 `{"cardIds":[101,102]}` 전송 | 201과 `candidateSetId`, `cardIds`, `missingLocationCardIds`, `candidates`. 중복·숙소·비활성·타 보드 카드는 400 |
| 2 | `POST /api/v1/candidate-sets/{candidateSetId}/constraints`를 본문 없이 호출 | 201과 `mode`, `constraints`, `missingLocationCardIds`. 재호출해도 유효한 사용자 수정은 유지됨 |
| 3 | `PATCH /api/v1/constraints/{constraintId}`에 `{"enabled":false}` 또는 `{"params":{"start":"18:00","end":"21:00"}}` 전송 | 200과 수정한 조건. 원문 근거를 보존하고 출처를 USER로 변경. 날짜는 `{"params":{"day":2}}`처럼 첫날부터 1로 계산 |
| 3 | `PATCH /api/v1/candidate-sets/{candidateSetId}/candidates/{cardId}/conditions/{type}`에 `params` 전송 | 200과 저장한 조건. 제안이 없는 `TIME_WINDOW`, `DAY_PIN`, `DURATION`을 직접 지정 |
| 3 | `PATCH /api/v1/candidate-sets/{candidateSetId}/candidates/{cardId}/required-visit`에 `{"enabled":true}` 또는 `{"enabled":false}` 전송 | 200과 `MUST_VISIT` 조건. 기존 모델 제안이 없는 카드에도 사용자 조건을 저장 |

저장한 후보는 응답의 `candidates`로 표시합니다. 각 항목은 요청 순서대로 `cardId`, `category`, `nameDesc`, `placeId`, `placeName`을 담습니다. 이후 보드에서 카드가 바뀌거나 사라져도 저장한 묶음과 표시 내용은 유지합니다. 위치 보완 등 변경 사항을 반영하려면 후보 묶음을 새로 저장합니다. 운영시간과 이동시간은 저장한 장소 ID로 계산 시점에 조회합니다.

[Flyway V12](src/main/resources/db/migration/V12__snapshot_candidate_cards.sql)는 기존 후보에 이관 시점의 값을 복사합니다. 과거에 삭제된 후보나 이미 만료된 초안은 복구하지 않습니다. 기존 서버는 새 필수 열에 값을 쓰지 않으므로 이전 버전의 쓰기를 중지한 뒤 새 서버를 시작합니다.

조건 해석에는 저장된 후보 중 `placeId`가 있는 카드만 보냅니다. 모델이 반환하는 조건의 대상과 방문 순서의 참조 대상도 이 범위로 제한합니다. 다른 카드에서 방문 순서를 지정할 수 있어 위치가 있으면 메모가 빈 카드도 함께 보냅니다. 위치가 있는 후보 중 해석할 메모가 하나도 없으면 모델 호출과 비용 예약을 건너뜁니다. 위치 없는 카드의 기본 체류시간, 유효한 사용자 수정과 위치 누락 안내는 유지하고 일정에서는 `NO_LOCATION`으로 제외합니다.

위치를 지정한 음식·카페 카드에 ‘성산 흑돼지, 저녁에’를 입력하면 기본 설정에서는 카테고리 체류시간 60분만 제안합니다. 유료 호출을 활성화하면 모델이 ‘저녁에’를 근거로 17~21시 시간대를 추가로 제안할 수 있습니다. [조건 유형과 출력 예시](src/main/resources/prompts/interpret-v2.txt)를 참고하세요.

- 모델이 방문 의도와 날짜·시간대를 해석하고 체류시간을 분으로 환산합니다. 서버는 응답 스키마, 후보 참조, 원문 인용, 값의 형식·범위와 중복을 검사합니다. 해당 카드의 이름·설명에서 연속된 1~100자를 그대로 인용해야 하며 공백만 있는 인용은 허용하지 않습니다. `ORDER`는 다른 후보를 참조하고 그 장소명 전체를 인용해야 합니다.
- `DAY_PIN`은 여행 기간 안의 일차이며 모델이 보낸 `-1`은 여행의 마지막 일차로 변환합니다. `TIME_WINDOW`는 24시간제 `HH:mm` 형식이며 시작 시각이 종료 시각보다 빨라야 합니다. 이전 `MEAL_SLOT` 응답은 해당 방문 시간대로 변환합니다. `UNSUPPORTED`는 비활성 상태로 표시합니다.
- 기본값과 해석된 체류시간 모두 `{"params":{"minutes":75}}`처럼 1~1440분 정수로 수정할 수 있습니다. 분 수를 저장하면 해당 조건을 적용하며, 해석된 체류시간을 끄면 카테고리 기본값으로 계산합니다. 체류시간과 필수 방문 변경은 재해석 없이 다음 일정 계산에 반영합니다.
- 서버는 메모를 정규식으로 다시 해석하지 않습니다. 모델이 ‘두 시간 머물자’를 그대로 인용하고 180분을 제안하면 원문 인용과 값의 범위 검사를 통과합니다. 회원은 확인 화면에서 조건을 수정하거나 끌 수 있습니다. 평가에서는 정답 120분과 비교해 해석 오류로 집계합니다.
- 한 카드에서 동일한 시간대나 체류시간이 반복되면 한 건만 저장합니다.
- `RULE_ONLY`의 `reason`은 설명 없음(`NO_TEXT`), 유료 호출 비활성화 또는 키 누락(`AI_DISABLED`), 비용 한도(`BUDGET_BLOCKED`), 모델 실패(`MODEL_FAILED`), 스키마 오류로 한 번 재시도한 뒤에도 실패(`INVALID_OUTPUT`)를 구분합니다. 기본 체류시간은 `CATEGORY_RULE`로 남습니다.
- 모델 호출 중에는 보드 잠금을 해제합니다. 저장할 때 보드 멤버십, 후보와 버전을 다시 확인합니다. 원본 카드가 바뀌어도 해석은 계속됩니다. 같은 묶음의 조건 변경 등으로 `409 ERR_CANDIDATE_SET_STALE`을 받으면 최신 조건을 확인하세요.
- 재해석하면 자동 조건만 교체합니다. 사용자가 끄거나 수정한 조건은 규칙 모드에서도 기존 ID·값·활성 여부를 유지합니다. 방문 날짜와 시간대는 기존 `original_window_json` 열에 최초 제안 값을 저장해 같은 제안이 다시 들어오면 사용자 수정을 우선합니다. 근거·참조·값이 유효하지 않은 수정은 `retired_at`을 기록해 현재 조건에서 제외합니다. 현재 조건을 읽을 때는 `conditions_revision = revision`이고 `retired_at IS NULL`인 행만 사용합니다.
- 이전에 중복 저장된 동일 카드·동일 분의 체류시간은 재해석할 때 정리합니다. 유효한 사용자 수정 중 비활성 조건을 우선하고, 상태가 같으면 ID가 가장 작은 한 건을 유지합니다. 나머지는 이력으로 남깁니다.

## 일정 초안 계산과 확정 (F12·F13)

보드 멤버가 조건을 확인한 뒤 CSRF 헤더와 함께 `POST /api/v1/candidate-sets/{candidateSetId}/itineraries`를 본문 없이 호출합니다. 해석이 끝난 후보의 최신 활성 조건을 사용하며 모델을 다시 호출하지 않습니다. 성공하면 `201`과 새 초안, 날짜별 방문·복귀 시간, 제외된 카드의 사유 코드와 설명을 반환합니다.

- 보드 멤버가 CSRF 헤더와 함께 `POST /api/v1/itineraries/{itineraryId}/confirm`을 본문 없이 호출하면 초안을 그대로 확정합니다. 같은 요청을 반복해도 `200`과 `{"itineraryId":7,"status":"CONFIRMED"}` 형식으로 응답합니다. 다시 계산하면 새 초안을 만듭니다.
- `GET /api/v1/boards/{boardId}/confirmed-itineraries`는 보드 멤버에게 확정 이력을 `items` 배열로 반환합니다. 항목에는 `itineraryId`, 최초 확정 시각 `confirmedAt`, 초안 생성 시각 `createdAt`, 방문 수 `visitCount`, 제외 수 `excludedCount`가 있습니다. 확정 이력이 없으면 빈 배열입니다. 최근 확정 순으로 정렬하고, [V14](src/main/resources/db/migration/V14__record_itinerary_confirmation_time.sql) 이전에 확정해 시각을 모르는 일정은 뒤에 생성 역순으로 표시합니다. 같은 확정 요청을 반복해도 순서가 바뀌지 않습니다.
- `GET /api/v1/boards/{boardId}/confirmed-itineraries/{itineraryId}`는 당시 저장한 결과를 일정 계산 응답 형식과 `CONFIRMED` 상태로 반환합니다. 조회 시 AI나 경로 계산을 호출하지 않습니다. 비멤버는 `403`, 비활성 보드나 해당 보드의 확정본이 아닌 일정은 `404`입니다.
- 해석이 필요하면 `409 ERR_CANDIDATE_SET_STALE`, 계산 중 조건 등 입력이 바뀌거나 이전 버전에서 만료된 초안을 확정하려 하면 `409 ERR_ITINERARY_STALE`을 반환합니다. 서로 모순되는 조건은 `422 ERR_NO_FEASIBLE_PLAN`의 `constraintIds`로 확인합니다.
- 순서가 없는 방문도 같은 날 양쪽 순서로 모두 배치할 수 없는지, 특정 구간에 필요한 명시적 체류시간이 가용 시간을 넘는지 확인합니다. 이 검사에 기본 체류시간과 영업·활동·이동시간을 포함하지 않습니다. 모든 방문 순서를 탐색하지 않으므로 복잡한 충돌 일부는 개별 제외로 표시될 수 있습니다.
- [TravelTimeProvider](src/main/java/com/travelcanvas/backend/model/service/itinerary/TravelTimeProvider.java)는 숙소와 후보 장소의 좌표를 OSRM Table에 보내 방향별 이동시간을 가져옵니다. 숙소를 비우면 제주국제공항 여객터미널에서 출발하고 돌아옵니다. 초 단위 값은 분 단위로 올림합니다. 위치가 있는 후보가 없거나 모든 방문지가 숙소와 같으면 경로 조회 없이 계산합니다.
- [V13](src/main/resources/db/migration/V13__create_travel_time_cache.sql)은 `travel_time_cache`와 내부 계산용 제주공항 장소를 추가합니다. OSRM 실측값을 출발지·도착지·프로필별로 저장합니다. OSRM 응답이 없거나 연결되지 않은 구간은 저장된 실측값을 쓰고, 실측값도 없는 구간은 직선거리와 평균 시속 30km를 기준으로 근사합니다. 근사한 구간이 있으면 `approximateTravel: true`를 반환합니다. 근사값은 캐시에 저장하지 않습니다. 필요한 좌표가 없거나 이동시간 행렬을 완성할 수 없으면 `503 ERR_ROUTING_UNAVAILABLE`을 반환합니다.
- [V10](src/main/resources/db/migration/V10__create_itineraries.sql)은 보드 비활성화 마이그레이션(V9) 다음에 시나리오별 예보와 초안 저장 테이블을 추가합니다. `board_forecast`에 예보가 없으면 날씨 조건을 확인하지 못한 후보에 `WEATHER_UNKNOWN`을 표시합니다.
- 독립 채점기는 초안 저장 전에 시간·순서 위반과 카드 누락·중복을 확인합니다. 점수와 제외 사유의 일치 여부는 평가 시에만 계산합니다. 필수 방문 미배정은 중간 점수에서 1점, 선호 미방문은 기본 미배정 벌점의 두 배, 회피 희망 방문은 기본 미배정 벌점만큼 차감합니다. 가중치는 팀 검토 전 개발용입니다.

OSRM 접속 주소의 기본값은 `http://127.0.0.1:5001`입니다. 다른 주소를 쓰면 `OSRM_BASE_URL`을 설정합니다. 자동차 프로필로 전처리한 뒤 다음 명령으로 기동합니다. `--max-table-size 316`은 일정 계산 API가 허용하는 장소 수를 수용합니다. [제주 OSRM 재현 문서](https://github.com/ssafy-1st-final-project/plan/blob/master/docs/planning/osrm-jeju-reproduction.md)

```bash
osrm-routed --algorithm mld --ip 127.0.0.1 --port 5001 --max-table-size 316 south-korea-261201.osrm
```

JDK 21에서 합성 이동시간 행렬과 H2로 계산 및 동시 수정 처리를 검증할 수 있습니다.

```powershell
.\mvnw.cmd "-Dtest=Itinerary*Test,OpeningHoursTest,ConstraintConcurrencyIntegrationTest,PlanScorerTest" test
```

## AI 단계 추적과 비용 기록

정리(`ARRANGE`)와 조건 해석(`INTERPRET`)은 시도마다 `ai_call_log`에 제공자·모델·프롬프트 파일명과 해시·토큰·추정 비용·지연·결과·트레이스 ID를 기록합니다. 재시도는 같은 트레이스에 별도 호출로 남습니다. 일정 계산에서 이어 받을 ID는 `candidate_set.trace_id`, `span_id`에 저장합니다.

`LANGFUSE_PUBLIC_KEY`와 `LANGFUSE_SECRET_KEY`를 모두 설정하면 전용 OpenTelemetry 전송기가 AI 단계만 비동기로 보냅니다. `LANGFUSE_BASE_URL`의 기본값은 `https://cloud.langfuse.com`이며 미국·일본·HIPAA 리전도 지원합니다. 키가 없거나 주소가 허용 목록 밖이거나 `test-db` 프로필이면 로컬에서만 ID를 발급합니다.

일반 요청과 외부 작성 자료는 메타데이터만 전송합니다. 입력과 출력 본문은 서버 내부에서 지정한 팀 합성 자료에만 허용합니다. 카드 이미지와 계정 정보는 모델 입력에서 제외합니다. 자동 테스트는 고정 응답과 로컬 모의 서버를 사용합니다.

### 브라우저 요청을 Langfuse에서 찾기

1. [Langfuse 프로젝트 설정](https://langfuse.com/faq/all/where-are-langfuse-api-keys)에서 프로젝트용 키를 발급합니다. 해당 백엔드가 실행되는 환경에 두 키와 [프로젝트 리전 주소](https://langfuse.com/security/data-regions)를 설정합니다. 개인 개발 환경에서는 Git에서 제외한 `Backend/.env`에 발급 화면의 세 줄을 붙여 넣고 서버를 다시 시작합니다. Langfuse 설정은 값 양쪽의 따옴표를 제거합니다. 프런트 환경 변수에는 넣지 않습니다.
2. 시작 로그의 `Langfuse export enabled`는 전송기를 만들었다는 뜻입니다. 실제 수신 여부는 아래 ID로 확인합니다. 모델 호출 스위치가 꺼져 있어도 규칙 모드 추적은 가능합니다.
3. 브라우저 개발자 도구의 Network에서 `POST …/constraints` 응답 헤더 `X-Trace-Id`를 복사해 Langfuse에서 찾습니다. 이어서 `POST …/itineraries`를 호출하면 같은 ID에 계산 단계가 붙습니다. 다시 해석하면 새 ID가 생깁니다. 정리 미리보기 `POST …/arrangements`는 별도의 ID를 발급합니다.
4. 후보 묶음 생성과 추적 시작 전의 인증·입력 오류에는 이 헤더가 없습니다. 로컬 전용 모드에서도 ID가 발급되므로 헤더만으로 Cloud 수신을 판단하지 않습니다.

| 관찰할 단계 | 확인할 내용 |
| --- | --- |
| `arrange` | 정리 미리보기를 저장하면 `outcome`에 `AI` 또는 `RULE_ONLY`를 기록합니다. 저장 전 권한 상실은 `BOARD_FORBIDDEN`, 보드 삭제는 `NOT_FOUND`, 그 밖의 처리 실패는 `FAILED`로 표시합니다. |
| `plan` | 조건 저장까지 마친 결과를 `outcome`에 기록합니다. 저장 전 조건 변경은 `CANDIDATE_SET_STALE`, 권한 상실은 `BOARD_FORBIDDEN`으로 표시합니다. `candidate_count`는 위치 없는 카드까지 포함한 전체 후보 수입니다. `NO_TEXT`는 위치가 있는 후보에 설명이 없는 경우, `AI_DISABLED`는 모델이 꺼진 경우입니다. |
| `INTERPRET` → `validate` | 시도별 모델·토큰과 `proposed_count`, `accepted_count`를 확인합니다. 카테고리 기본값과 사용자 수정은 이 수에 포함하지 않습니다. |
| `validate` | `proposed_must_visit`이 0이면 그 응답에 필수 방문 제안이 없었습니다. 제안보다 `accepted_must_visit`이 작으면 검증에서 제외됐습니다. 폐기 사유는 전체 조건 기준으로 `rejected_missing_card`, `rejected_evidence`, `rejected_range`, `rejected_duplicate`, `rejected_schema`에 집계합니다. 정상적인 빈 배열은 0건으로 기록합니다. JSON이 잘리거나 최상위 구조가 잘못되면 건수를 생략하며 `INVALID_OUTPUT`과 재시도 기록을 확인할 수 있습니다. 배열 안의 항목이 스키마를 위반하면 전체 제안 수를 `rejected_schema`에 기록합니다. |
| `itinerary` → `solver` → `explain` | `active_constraint_count`는 솔버에 전달한 명시 조건 수입니다. `visited_count`와 `excluded_count`, `excluded_no_location_count` 등으로 방문과 제외를 구분합니다. 경로를 구하지 못하면 `itinerary`에 `ROUTING_UNAVAILABLE`이 남고 솔버 단계에 도달하지 않습니다. |

유형별 건수와 폐기 사유는 요청 단위 집계입니다. 여러 카드 중 특정 카드가 빠진 이유는 같은 입력을 합성 사례로 재현해 확인합니다.

로컬에서 다음 명령으로 브라우저 응답 헤더 연결, 검증·솔버 집계, 원문 차단과 수신기 오류 처리를 검사합니다.

```powershell
.\mvnw.cmd "-Dtest=AiTracingConfigTest,AiTracingTest,ArrangementClassifierTest,ArrangementIntegrationTest,ConstraintInterpreterTest,ConstraintIntegrationTest,ItineraryIntegrationTest,SwaggerIntegrationTest" test
```

## 기본 체류시간으로 일정 생성과 독립 채점 (WBS 6.1)

JDK 21에서 `Backend/`를 작업 폴더로 두고 다음 명령을 실행합니다. DB, OSRM, AI 키 없이 [고정 입력](src/test/resources/planner/a0-jeju.json)을 사용합니다.

```powershell
.\mvnw.cmd "-Dtest=DefaultStayPlannerTest,PlanScorerTest" test
```

첫날은 101번 카드에 09시 20분부터 10시 20분까지 머무릅니다. 다음 장소까지 15분이 걸리고 두 번째 영업 구간이 시작되는 11시까지 기다립니다. 둘째 날에는 103번 카드를 방문합니다. 숙소 복귀를 포함한 이동시간은 105분입니다. 미배정 3건은 종일 휴무, 위치 누락, 운영시간과 활동시간 불일치로 나뉩니다.

| 입력과 결과 | 처리 방식 |
| --- | --- |
| [Trip](src/main/java/com/travelcanvas/backend/model/service/planner/Trip.java) | 여행 시작일, 일수, 공통 활동시간, 숙소 장소 ID, 카드 ID·카테고리·장소·날짜별 운영 구간, 방향별 이동시간(분)을 받습니다. 같은 장소 간 이동은 0분입니다. 휴무일은 빈 배열로 지정하고 날짜나 경로가 누락되면 입력 오류로 처리합니다. |
| [ItineraryPlanner](src/main/java/com/travelcanvas/backend/model/service/planner/ItineraryPlanner.java) | 숙소 카드를 거부하고 위치 없는 카드는 `NO_LOCATION`으로 분리합니다. Timefold 2.9.0이 하루별 방문 목록을 계산합니다. 평가 재현을 위해 시드 42, 지역 탐색 최대 100단계 또는 이동 검토 10,000회를 사용합니다. 최적해를 보장하지는 않습니다. |
| [PlanScorer](src/main/java/com/travelcanvas/backend/model/service/eval/PlanScorer.java) | 원본 입력과 결과로 구간별 이동시간, 체류시간, 운영시간, 숙소 복귀 시각, 카드 중복·누락을 검사합니다. 솔버가 보고한 점수를 사용하지 않습니다. 미배정 사유 일치 건수는 시간 위반과 따로 기록합니다. |

**개발용 점수 기준**은 팀 검토 전 임시값입니다. [체류시간](src/main/java/com/travelcanvas/backend/model/service/constraint/CategoryRules.java)은 관광지와 음식·카페 60분, 체험 90분, 쇼핑 45분, 기타 30분입니다. 방문은 한 운영 구간 안에 끝나야 하고 숙소 복귀까지 하루 활동시간 안에 들어야 합니다.

여러 날에 걸친 여행은 방문 선호를 우선한 뒤 이동시간과 날짜별 활동량을 함께 고려합니다. 날짜가 지정된 방문은 해당 날짜에만 넣습니다. 방문지가 적거나 하루에 모여 있거나 숙소를 다시 오가는 비용이 크면 빈 날이 생길 수 있습니다.

- 이동 1분당 1점을 차감합니다. [날짜별 활동량](src/main/java/com/travelcanvas/backend/model/service/planner/DayBalance.java)은 숙소 출발과 복귀를 포함한 이동시간에 체류시간을 더한 값입니다. 대기시간은 제외합니다.
- 이틀 이상이면 하루별로 `활동량(분)² ÷ 하루 활동 가능 시간(분)`의 정수 부분을 추가로 차감합니다. 같은 1시간을 더해도 이미 바쁜 날에 붙이면 더 많이 차감됩니다. 여행 일수와 전체 방문 수 중 작은 값에서 실제 방문한 날짜 수를 뺀 만큼 하루당 30점을 더 차감합니다.
- 미배정 기본 벌점은 가능한 전체 이동·분산 벌점 상한보다 1점 큽니다. 하루 활동 가능 시간을 W분으로 두면 당일 여행은 `W + 1`, 이틀 이상은 `일수 × (W + max(W, 30)) + 1`입니다. 위 2일 예시에서 W는 300분이고 위치 없는 105번은 계산에서 빠집니다. 나머지 미배정 2건에 각 1,201점, 이동 105분, 활동량 165분과 150분에 각각 90점과 75점을 차감하여 `hard=0, medium=0, soft=-2672`입니다.

솔버가 정한 방문 시각을 유지하면서 숙소 출발부터 복귀까지 빈 구간을 확인합니다. 운영시간과 양방향 이동을 확인하고 필수 방문을 우선한 뒤 미배정·이동·분산 벌점이 가장 많이 줄어드는 후보를 한 장씩 넣고 다시 검사합니다. 여행 내내 휴무면 `CLOSED`, 활동시간과 겹치는 운영 구간에 체류시간이 들어가지 않으면 `WINDOW_CONFLICT`, 기존 방문 시각을 유지하며 넣을 수 없으면 `NO_TIME`입니다. 채점기도 별도로 삽입 가능성을 확인합니다.

## 조건 해석 프롬프트 등록과 수동 전환

| 서버 설정 | 기본값과 역할 |
| --- | --- |
| `LANGFUSE_PROMPT_NAME` | `itinerary-conditions`로 조건 해석 지시문을 카드 정리 지시문과 구별합니다. 등록할 때 같은 이름을 사용합니다. |
| `LANGFUSE_PROMPT_CACHE_SECONDS` | `60`. 요청마다 원격 조회하는 비용을 줄이면서 시연 중 약 1분 안에 운영 변경을 확인하도록 정했습니다. 0이면 매 분석마다 조회합니다. |
| `LANGFUSE_PROMPT_TIMEOUT_MS` | `2000`. 조회 장애가 모델 대기 시간에 미치는 영향을 제한합니다. |
| `LANGFUSE_BASE_URL`, `LANGFUSE_PUBLIC_KEY`, `LANGFUSE_SECRET_KEY` | 위 추적 설정과 같습니다. 키가 하나라도 없으면 원격 읽기와 전송을 모두 생략합니다. |
| `AI_PROVIDER`, `AI_PAID_CALLS_ENABLED` | 위 F14의 키와 예산 설정을 따릅니다. Langfuse 연결로 유료 호출을 활성화할 수 없습니다. |

1. [기본 지시문](src/main/resources/prompts/interpret-v2.txt)의 전체 내용을 줄바꿈까지 유지해 Langfuse의 **Text** 프롬프트로 등록합니다. `{{TIME_WINDOWS}}` 외의 변수를 넣지 않습니다. [응답 형식](src/main/resources/prompts/interpret-schema.json), 시간대 표, 모델과 검증기는 서버에서 관리합니다. 처음 설정할 때 첫 버전에 `production`을 붙입니다. 이미 운영 중이면 새 번호를 평가한 뒤 라벨을 옮깁니다.
2. 변경 이유를 기록해 같은 이름으로 새 버전을 만듭니다. 검토 중인 버전에는 선택적으로 `candidate`를 붙입니다. 카탈로그는 라벨이 없는 버전까지 최신순으로 보여 줍니다. 운영 라벨을 옮기지 않고도 과거 버전을 다시 평가할 수 있습니다. 정답·채점 메모나 예시 번호가 들어간 버전은 비교에서 제외합니다. DEV 번호가 포함된 지시문은 서버도 중단하지만, 정답 누출 여부는 사람이 검토합니다. 운영과 평가 모두 카드 문구나 이미지를 지시문에 포함하지 않습니다.
3. 아래 절차로 두 실행을 비교합니다. 검토자가 채택하기로 결정한 경우에만 Langfuse에서 `production`을 수동으로 옮깁니다. TTL 만료 후 새 분석을 시작하고 `X-Trace-Id`에 해당하는 `INTERPRET` 기록의 이름·번호·해시를 확인합니다. 복구 시 같은 라벨을 직전 번호에 돌리고 다시 확인합니다. 앱은 라벨을 변경하지 않습니다.
4. 한 분석의 재시도와 한 평가 전체는 최초에 확인한 사본을 유지합니다. 운영 조회 실패 시 프로세스 메모리의 마지막 정상 운영본(`LAST_GOOD`), 내장본(`BUILTIN`) 순으로 사용합니다. 재기동 직후 사본이 없으면 내장본입니다. 모델을 사용할 수 없으면 `RULE_ONLY`로 처리합니다. 저장된 카드·수정 조건·확정 일정에는 소급 적용하지 않습니다.

Flyway V18은 `ai_call_log`에 nullable `prompt_name`, `prompt_version`, `prompt_source`를 추가합니다. 과거 행을 변경하지 않습니다. 해시는 시간대 치환과 CRLF 정규화 후의 시스템 지시문, LF 하나, 응답 스키마의 UTF-8 바이트로 계산한 SHA-256입니다. 서비스의 형식 오류 재시도에는 안내가 붙으므로 같은 번호여도 해시가 다릅니다.

## 개발자 벤치마크 (F17)

[제주 DEV 20개](eval/datasets/dev/README.md)의 입력과 정답은 교차 검수 전 초안입니다. 두 사람이 정답과 채점 기준을 검토한 예시만 실모델 평가에 사용하세요.
DEV 자료는 최초 조회 시 서버 메모리에 보관합니다. 입력이나 정답을 수정하면 서버를 다시 시작하세요. 회원 보드를 입력으로 받지 않습니다. 일반 회원과 개발자의 여행 보드는 모두 `REAL_USER`입니다.

### 권한과 API

V16에서 기존 회원을 포함해 `user_account.developer`를 기본 해제합니다. V17은 제공자별 비용 예약 잠금 행을 만듭니다.
격리 개발 DB 관리자가 합성 테스트 회원 한 명의 ID를 확인한 뒤 아래 바인딩 SQL로 부여하거나 회수합니다.
활성 계정 한 건만 바뀌었는지 확인합니다. 로그인 상태에서도 다음 요청부터 적용됩니다.
닉네임 변경·계정 생성 API에서는 권한을 받을 수 없고 보드 멤버십에는 변화가 없습니다.

```sql
UPDATE user_account SET developer = TRUE WHERE user_id = ? AND deleted_at IS NULL;
UPDATE user_account SET developer = FALSE WHERE user_id = ? AND deleted_at IS NULL;
```

`GET /api/v1/me`의 `developer`로 메뉴를 표시합니다. 아래 경로는 `/api/v1/benchmarks` 아래에 있습니다.
미인증 401, 권한 없음 403, 변경 요청의 CSRF 누락 403입니다. 일반 회원의 기존 여행 API 계약은 같습니다.

| 요청 | 결과 |
| --- | --- |
| GET /catalog | DEV 예시, 전체 번호 `promptVersions`, `productionVersion`·`candidateVersion`(조회 실패 시 null), 모델, 단위, 단가와 잔여 예산 |
| POST /runs | 202로 한 버전을 접수합니다. 응답이 끊기면 같은 ID로 조회합니다. |
| GET /runs | 최근 실행부터 상태·비용과 예시별 결과 목록 |
| GET /runs/{id} | 버전, 실행 설정, 실패 사유, 원문·기대 조건·추출 조건·방문 일정과 호출 ID. 없으면 404 |
| GET /runs/{id}/csv | 새 실행은 최신 체크포인트에서 UTF-8 CSV 생성, 구버전은 원본 다운로드. 없으면 404 |

모델을 부르지 않는 고정 응답 점검은 다음과 같이 보냅니다.

```json
{"requestId":"49bf7e80-cfa2-437f-b22f-501e45115503","scenarioIds":["dev01","dev02"],"repeats":2,"mode":"FIXED","provider":"GMS","estimatedCost":0}
```

- 실모델은 `mode=LIVE`와 양의 정수 `promptVersion`, `GET /catalog`의 `models`에서 고른 `model`을 보냅니다. GMS는 `gpt-6-luna`(기본)와 `gpt-6.1-sol`(평가 전용)을 모두 `/v1/responses`로 호출합니다. OpenAI 직접 연결은 `gpt-6.2-sol`을 사용합니다. 모델을 생략하면 제공자의 기본값을 사용합니다. 무료 점검과 재생에 모델을 지정하면 거절합니다.
- 예상 비용은 선택한 모델의 `estimatedCost × 예시 수 × repeats`입니다. 1~10회 반복을 선택할 수 있습니다. `catalog.model`과 `estimates.INTERPRET`는 기본 모델과 그 모델의 건당 예상 비용입니다.
- GMS Sol의 건당 예상 비용은 **60.64크레딧**입니다. 프롬프트 v2로 `dev20`을 한 번 실행한 사용량을 적용했습니다. 입력 1,092토큰 × 0.02크레딧과 출력 388토큰 × 0.1크레딧을 합한 값입니다. Luna와 OpenAI 직접 호출은 입력 7천·출력 2천 토큰을 가정해 각각 건당 17크레딧과 0.034달러로 계산합니다.
- 두 GMS 모델은 같은 예산을 씁니다. 호출 전에는 요청 크기와 최대 출력량을 기준으로 예산을 예약하므로 예상 비용보다 잔액이 커도 호출이 차단될 수 있습니다. 응답에서 사용량을 확인하면 선택한 모델의 토큰 단가로 정산합니다. OpenAI는 설정 총액과 프로젝트 100달러 한도, 평가 누적 40달러 한도를 함께 적용합니다.
- 실행마다 새 UUID를 사용합니다. 같은 ID로 모델을 바꿔 재접수할 수 없습니다. 모델 선택은 해당 평가에만 적용하며 회원의 카드 정리와 조건 해석은 기본 모델을 유지합니다.
- GMS의 `LIVE` 평가는 Luna와 Sol을 모델별 한 건씩 동시에 실행할 수 있습니다. 각 실행은 별도 ID를 쓰고 예시와 반복을 순서대로 처리합니다. 같은 모델의 중복 실행은 차단합니다. 무료 점검, 재생, 점수 재전송과 OpenAI 직접 호출 평가는 단독으로 진행합니다. 웹과 CLI가 같은 `.runs/writer.lock`을 사용하므로 파일의 구간 잠금을 지원하는 저장소가 필요합니다.
- 선택·제공자·견적 오류는 400, 동시 실행 충돌은 409입니다. 접수된 ID는 재과금하지 않습니다. 같은 ID에 다른 버전·예시·횟수·비용 등 변경된 요청을 보내면 400으로 거절합니다. 평가 대상에는 라벨을 요구하지 않습니다. 지정한 번호·이름·Text 형식·내용을 확인할 수 없으면 `PROMPT_UNAVAILABLE`로 과금 전에 중단합니다.
- `LIVE`에서 한 회차의 원문 근거 탈락률이 5%를 넘으면 그 회차는 `FAILED`(`EVIDENCE_LIMIT`)로 기록합니다. 같은 시나리오의 남은 회차만 `STOPPED`(`SCENARIO_EVIDENCE_LIMIT`)로 남기고 다른 시나리오는 계속 평가합니다. 전체 실행은 나머지 평가를 마친 뒤 `FAILED`로 표시합니다.
- 모델 장애·유료 호출 비활성화·사용량 누락·호출 한도 초과·예산 부족·채점 오류가 발생하면 전체 실행을 중단합니다(`STOPPED`). 완료 행과 미실행 사유를 보존하고 사용량 미확인 시 예약을 유지합니다.
- 웹과 CLI는 같은 DB와 영속 디렉터리 `benchmark.directory`(기본 `eval`)를 공유합니다. 파일 잠금과 원자적 교체가 필요합니다. `.runs/{id}.json`, `interpretations/{id}/{예시}-{반복}.json`, `results/{id}.csv`와 DB 비용 장부를 함께 보존하세요. `.runs`는 Git에 올리지 않습니다. CSV만 남은 과거 DEV 자료도 읽을 수 있지만 원문이나 버전을 추정하지 않습니다. [과거 파일럿](https://github.com/ssafy-1st-final-project/backend/blob/5a21666/eval/results/1b898e63-e31f-45b0-947f-5730b48f32f9.csv)은 문제 발견용입니다.
- 실행과 CSV의 `runId`·`traceId`를 장부의 `eval_run_id`·`trace_id`와 맞추고, [Langfuse 호출 기록](https://langfuse.com/docs/prompt-management/features/link-to-traces)의 프롬프트와 `promptName`, `promptVersion`, `promptSource`, `promptHash`를 대조합니다. CSV의 열 이름은 snake_case입니다. 변경된 값으로 과거 기록을 다시 쓰지 않습니다.
- 두 실행의 예시 ID와 반복 번호가 같은 완료 쌍만 비교합니다. 입력·정답·모델·설정·검증기·솔버·채점 기준이 다르거나 무료 점검·재생·버전 없는 과거 이력이면 개선 폭을 표시하지 않습니다. [지표 정의](eval/standards/itinerary-conditions.json)에 따라 분자와 분모를 합산합니다. 예를 들어 2개를 전달해 2개 충족한 경우 100%, 전체 정답 4개 중 3개를 반영한 경우 75%입니다.

### 식사 시간과 일정 반영률

[DEV 고정 응답과 정답](eval/datasets/dev/README.md#결과-읽기)은 모두 식사 시간을 `TIME_WINDOW`로 기록합니다. 표기를 통일하기 전의 실행은 당시 입력·정답과 현재 자료가 [변환 이력](eval/datasets/dev/history/visit-windows.json)에 맞을 때만 같은 자료로 인정해 다시 채점합니다. 실행별 원본 해시는 유지합니다.

- 새 내장 지시문과 응답 형식에서 식사 시각은 `TIME_WINDOW`만 사용합니다. Langfuse 지시문에 `MEAL_SLOT`이 들어 있으면 [기존 응답 형식](src/main/resources/prompts/interpret-schema-v1.json)과 기존 시간대 표를 사용합니다. 새 지시문을 작성할 때는 이 이름을 생략합니다. 두 형식은 실제 요청의 설정 해시가 달라서 버전만 바꾼 비교로 합산하지 않습니다.
- 식사 시간은 방문 시간대(`TIME_WINDOW`)로 저장·수정·계산합니다. 기존 프롬프트와 저장본의 `MEAL_SLOT`은 아침 07:00~10:00, 점심 11:00~14:00, 저녁 17:00~21:00으로 변환합니다. V20 마이그레이션은 회원이 처음 수정하거나 끄는 시점의 원래 구간을 보관할 열을 추가합니다. 재분석해도 같은 제안으로 수정값을 덮어쓰지 않습니다.
- 전체 정답 기준 반영률 옆에 한 일정에서 함께 지킬 수 있는 최대 정답 수(`achievable_conditions`)와 실제로 함께 지킨 수(`achievable_reflected`), 그 비율(`achievable_satisfaction`)을 표시합니다. 정답의 날짜·시간대·날씨·체류와 이동·영업시간을 함께 확인합니다. 날짜 충돌 등으로 계산할 수 없거나 위치가 있는 후보가 12장을 넘으면 측정하지 않습니다. 분모가 0이면 비율을 생략합니다.
- 예시별 `detail.exclusions`는 솔버에 실제로 전달한 조건을 바탕으로 제외 사유를 설명합니다. 과거 실행은 완료한 모든 회차의 입력·정답·방문 기록과 제외 코드를 검증한 경우에만 조회용 점수를 다시 계산합니다. 이때 `detail.reconstructed`가 참이고 `detail.originalMetrics`에는 당시 지표가 남습니다. 조회는 모델·솔버를 재실행하거나 CSV와 Langfuse를 덮어쓰지 않습니다.

### CLI와 재현

JDK 21, 격리한 개발 DB와 영속 평가 경로를 사용합니다. 저장소 밖에서 실행하면 빌드에 사용한 40자리 `GIT_COMMIT`을 제공합니다. 다음은 GMS 설정에서 모델을 부르지 않는 명령입니다.

```powershell
.\mvnw.cmd clean verify
$jar = (Get-ChildItem target/*.jar | Select-Object -First 1).FullName
$cli = @('-jar', $jar, '--spring.main.web-application-type=none')
$selection = @('--scenarios=dev01,dev02', '--repeats=2', '--provider=GMS')
$run = [guid]::NewGuid()
java @cli --benchmark=quote --mode=LIVE "--run-id=$run" @selection
java @cli --benchmark=quote --mode=LIVE --model=gpt-6.1-sol "--run-id=$run" @selection
java @cli --benchmark=run --mode=FIXED "--run-id=$run" @selection
java @cli --benchmark=run --mode=REPLAY "--run-id=$([guid]::NewGuid())" "--replay-of=$run" @selection
```

목록 조회에 실패하면 별도로 확인한 운영·후보 번호만 표시합니다. CLI에서는 `--prompt-version`으로 같은 이름의 등록 번호를 직접 지정해도 됩니다. 실모델 실행은 비용이 발생합니다. 화면의 유료 실행 동의 또는 다음 별도 명령으로 한 버전씩 시작합니다. 먼저 견적과 한도, 정답 검수 여부를 확인하고 1·2를 실제 운영·후보 번호로 바꾸세요. 첫 실행이 중단됐다면 원인을 확인한 뒤 후속 실행을 결정합니다.

```powershell
$baseId = [guid]::NewGuid()
java @cli --benchmark=run --mode=LIVE "--run-id=$baseId" --prompt-version=1 @selection
$candidateId = [guid]::NewGuid()
java @cli --benchmark=run --mode=LIVE "--run-id=$candidateId" --prompt-version=2 @selection
```

`LIVE`는 이전 해석을 읽지 않습니다. `REPLAY`는 원본 DEV CSV에서 예시와 반복 번호를 확인하고 해당 회차의 해석 파일이 모두 있을 때만 접수합니다. 입력·해석 해시를 확인한 뒤 저장된 조건으로 다시 계산합니다. 점수 전송 실패 시 `java @cli --benchmark=resend "--run-id=$baseId"`로 미전송 점수와 상세 링크만 복구합니다. 모델을 재호출하지 않습니다. 자동 검증은 `PromptComparisonIntegrationTest`의 로컬 모의 Langfuse·모델과 H2만 사용합니다. 모의 점수는 품질 판단 근거로 사용할 수 없습니다.

모의 통합 검증은 JDK 21에서 `./mvnw clean verify`를 사용합니다. `test-db`는 실제 모델과 Langfuse 전송을 비활성화합니다. Python 3.10 이상에서 `python -B -m unittest eval.test_verify_cloud`로 외부 연결 없이 대조 도구도 검사할 수 있습니다. 별도의 Cloud 연동 검증에서는 `python eval/verify_cloud.py <실행 UUID>`로 DEV CSV와 전송한 호출·점수를 조회해 대조합니다. 키가 없으면 원격 조회를 시작하지 않습니다.

## 카카오 설정

`local,kakao` 프로필은 `KAKAO_CLIENT_ID`와 `KAKAO_CLIENT_SECRET`을 환경 변수에서 읽습니다. Swagger도 열려면 `local,swagger,kakao`를 사용합니다. 카카오 개발자 앱에서 카카오 로그인을 켜고, REST API 키의 클라이언트 시크릿과 `profile_nickname` 동의 항목을 설정합니다. 브라우저가 사용하는 주소의 `/login/oauth2/code/kakao`를 리다이렉트 URI로 등록합니다. [카카오 로그인 설정](https://developers.kakao.com/docs/latest/ko/kakaologin/prerequisite)

1. 프런트는 브라우저를 `GET /oauth2/authorization/kakao`로 이동시킵니다. 같은 출처에서 개발할 때는 `/api`, `/oauth2`, `/login/oauth2`를 백엔드로 프록시합니다.
2. `GET /login/oauth2/code/kakao`가 성공하면 앱의 `/login`으로 돌아옵니다. 카카오가 거절했거나 콜백에 실패하면 `/login?error=oauth`로 이동합니다.
3. 프런트는 `GET /api/v1/me`에서 로그인 방식, 닉네임, `onboarded`를 확인합니다. 첫 카카오 로그인에서 받은 닉네임은 기본값으로 표시할 수 있습니다. 닉네임이 없는 경우 빈 문자열을 반환합니다.
4. `onboarded`가 `false`이면 CSRF 토큰을 새로 받고 `POST /api/v1/me/onboarding`에 `{ "nickname": "제주친구" }`를 보냅니다. 가입 완료 응답을 받은 뒤 보드 화면 또는 같은 탭에 보관한 내부 초대 경로로 이동합니다.

닉네임 확인 전에는 보호 API가 `403 ERR_ONBOARDING_REQUIRED`를 반환합니다. 카카오 토큰은 콜백에서 사용자 정보를 가져올 때 사용하고, 앱 세션에는 내부 사용자 식별자를 사용합니다.

탈퇴 후 [카카오 연결 해제](https://developers.kakao.com/docs/ko/kakaologin/rest-api#unlink)를 요청하려면 서버 환경 변수 `KAKAO_ADMIN_KEY`에 서비스 앱 어드민 키를 설정합니다. 프런트에는 전달하지 않습니다. 키가 없거나 외부 요청이 실패하면 실패 사실만 기록하며 앱 탈퇴와 접근 차단은 유지됩니다.
