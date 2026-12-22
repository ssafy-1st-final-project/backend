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

단일 서버에서 로그아웃은 현재 세션과 연결된 WebSocket을 종료합니다. 탈퇴는 DB 커밋 후 해당 계정의 전체 세션과 WebSocket을 종료합니다.

## 보드 WebSocket 구독

1. 로그인과 온보딩 후 같은 출처의 `/ws`에서 WebSocket 연결을 엽니다.
2. 로그인 뒤 `GET /api/v1/auth/csrf`에서 받은 `headerName`과 `token`을 STOMP `CONNECT` 헤더에 넣습니다.
3. `/topic/boards/{boardId}`를 구독합니다. 서버가 보드를 확인하고 현재 계정이 멤버인 경우 구독을 허용합니다.

HTTP 연결 단계에서 미인증은 `401`, 온보딩을 마치지 않았거나 다른 출처에서 연결하면 `403`을 받습니다. WebSocket 전환 뒤 STOMP `CONNECT`나 `SUBSCRIBE`가 거부되면 서버가 `ERROR` 프레임을 보내고 연결을 닫습니다. 카드 변경 요청에는 기존 HTTP API를 사용합니다.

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

카드 정리와 일정 조건 해석은 서버를 시작할 때 같은 제공자를 선택합니다. 서버 환경 변수 또는 Git에서 제외한 `Backend/.env`를 사용합니다. 파일을 사용할 때는 `Backend`에서 서버를 실행합니다.

| `AI_PROVIDER` | 호출 경로 및 모델 | 필요한 키 | 앱에서 관리하는 누적 상한 |
| --- | --- | --- | --- |
| `GMS` | [SSAFY GMS](https://gms.ssafy.io/web/guide/gpt-4o-mini) · `gpt-4o-mini` | `GMS_API_KEY` | `GMS_BUDGET_CREDITS` 기본 25,000크레딧 |
| `OPENAI` | OpenAI 직접 호출 · `gpt-6.2-sol` | `OPENAI_API_KEY` | `AI_BUDGET_USD` 기본 15달러 |

1. [.env.example](.env.example)은 GMS를 선택하고 유료 호출을 꺼 둡니다. 기존 서버에서 `AI_PROVIDER`를 생략하면 OPENAI를 유지합니다. 알 수 없는 제공자 값은 시작 시 거절합니다.
2. 실제 호출이 필요할 때 선택한 키만 설정하고 `AI_PAID_CALLS_ENABLED=true`로 변경한 뒤 재시작합니다. 스위치가 꺼져 있거나 선택한 키가 비어 있으면 외부 호출과 비용 예약을 생략합니다. 키 누락·예산 초과·호출 실패 시 다른 제공자로 자동 전환하지 않습니다.
3. [V11](src/main/resources/db/migration/V11__separate_gms_credits.sql)은 기존 장부를 OPENAI로 보존합니다. 단일 서버에서 정리와 해석의 진행 중인 예약액과 누적 금액을 같은 제공자끼리 합산합니다. 사용량이 불명확하면 예약액을 유지합니다. GMS는 입력·출력 1천 토큰당 각각 1.5·6크레딧, OpenAI는 100만 토큰당 각각 2·10달러를 적용합니다. 팀의 다른 앱에서 사용한 크레딧은 [GMS 사용 현황](https://gms.ssafy.io/web/student/usage)에서 따로 확인합니다.

정리는 모델이 필요한 카드를 10장씩 나눠 요청당 최대 3묶음을 동시에 처리합니다. 각 묶음의 응답을 10초까지 기다리고, 한 묶음이라도 실패하면 전체에 G0를 적용합니다. 조건 해석은 후보 사이의 방문 순서를 읽을 수 있도록 전체를 함께 보내고 시도당 30초까지 기다립니다. 각 호출은 별도로 비용을 예약하고 기록합니다.

자동 테스트는 `test-db` 프로필에서 외부 모델을 등록하지 않습니다. 로컬 HTTP 모의 서버로 인증 헤더, 요청 경로, 모델과 응답 스키마를 확인합니다.

## AI 정리 미리보기 (F07)

온보딩을 마친 보드 멤버가 로그인 세션과 CSRF 헤더를 포함해 `POST /api/v1/boards/{boardId}/arrangements`로 JSON `{"axis":"REGION"}` 또는 `{"axis":"THEME"}`를 보냅니다. 활성 카드가 없으면 `400 ERR_NO_CARDS`, 기준이 없거나 잘못됐으면 `400 ERR_INVALID_AXIS`를 반환합니다.

- 성공하면 `201`과 함께 `arrangementId`, `status=PREVIEW`, `axis`, `mode`, 묶음별 카드 수(`groups`), 카드별 분류·근거와 이동 전후 좌표(`items`)를 반환합니다. 두 축을 모두 분류하고 선택한 축으로만 묶습니다. 미분류는 마지막에 둡니다.
- 권역과 테마를 전환할 때는 `{"axis":"THEME","sourceArrangementId":12}`처럼 직전 미리보기 ID를 함께 보낼 수 있습니다. 같은 보드에서 본인이 만든 미적용 AI 미리보기이고 축이 다르며 카드 목록·버전, 모델과 프롬프트가 일치하면 분류를 재사용합니다. 배치와 미리보기 ID는 매번 새로 만듭니다. ID를 생략하거나 조건이 맞지 않으면 다시 분류합니다.
- G0 규칙은 연결된 장소의 주소·이름과 관광 분류를 사용합니다. 장소가 없으면 카테고리로 확정 가능한 테마만 정합니다.
- G1은 이름·설명이 있는 카드에서 장소가 없으면 권역을, G0가 테마를 정하지 못했으면 테마를 요청합니다. 서버는 카드 ID, 요청한 축, 중복, 허용 목록과 원문 인용을 검사합니다. 인용문을 잘못 해석한 배정은 미리보기에 남아 G1 평가 대상이 됩니다. 이미지와 계정 정보는 모델에 보내지 않습니다.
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

음식·카페 카드에 ‘성산 흑돼지, 저녁에’를 입력하면 기본 설정에서는 카테고리 체류시간 60분만 제안합니다. 유료 호출을 활성화하면 모델이 ‘저녁에’를 근거로 17~21시 시간대를 추가로 제안할 수 있습니다. [조건 유형과 출력 예시](src/main/resources/prompts/interpret-v1.txt)를 참고하세요.

- 모델이 반환한 조건은 해당 후보의 원문에 있는 근거와 유효한 값을 요구합니다. 잘못된 참조와 근거는 버립니다. `UNSUPPORTED`는 비활성 상태로 표시합니다. 사용자는 시간대, 날짜와 체류시간을 변경하거나 해석된 조건을 끌 수 있습니다.
- 기본값과 해석된 체류시간 모두 `{"params":{"minutes":75}}`처럼 1~1440분 정수로 수정할 수 있습니다. 분 수를 저장하면 해당 조건을 적용하며, 해석된 체류시간을 끄면 카테고리 기본값으로 계산합니다. 체류시간과 필수 방문 변경은 재해석 없이 다음 일정 계산에 반영합니다.
- 방문 의도·부정·선택, 이동과 체류의 구분, 방문 순서는 모델이 해석합니다. 서버는 후보 참조와 원문 인용, 날짜·시간대 기준과 단위 환산을 검사합니다. ‘이동 2시간’을 체류 120분으로 잘못 제안하면 확인 화면에 남고 사용자가 끄기 전까지 계산에 반영됩니다. 같은 인용을 180분으로 환산하면 폐기합니다.
- 한 카드에서 동일한 시간대나 체류시간이 반복되면 한 건만 저장합니다.
- `RULE_ONLY`의 `reason`은 설명 없음(`NO_TEXT`), 유료 호출 비활성화 또는 키 누락(`AI_DISABLED`), 비용 한도(`BUDGET_BLOCKED`), 모델 실패(`MODEL_FAILED`), 스키마 오류로 한 번 재시도한 뒤에도 실패(`INVALID_OUTPUT`)를 구분합니다. 기본 체류시간은 `CATEGORY_RULE`로 남습니다.
- 모델 호출 중에는 보드 잠금을 해제합니다. 저장할 때 보드 멤버십, 후보와 버전을 다시 확인합니다. 원본 카드가 바뀌어도 해석은 계속됩니다. 같은 묶음의 조건 변경 등으로 `409 ERR_CANDIDATE_SET_STALE`을 받으면 최신 조건을 확인하세요.
- 재해석하면 자동 조건만 교체합니다. 사용자가 끄거나 수정한 조건은 규칙 모드에서도 기존 ID·값·활성 여부를 유지합니다. 근거·참조·값이 유효하지 않은 수정은 `retired_at`을 기록해 현재 조건에서 제외합니다. 현재 조건을 읽을 때는 `conditions_revision = revision`이고 `retired_at IS NULL`인 행만 사용합니다.
- 이전에 중복 저장된 동일 카드·동일 분의 체류시간은 재해석할 때 정리합니다. 유효한 사용자 수정 중 비활성 조건을 우선하고, 상태가 같으면 ID가 가장 작은 한 건을 유지합니다. 나머지는 이력으로 남깁니다.
- 선호 조건은 원문에서 선호를 드러내는 표현과 부정 여부를 확인합니다. 방문 순서는 원문 속 장소명 전체를 대조합니다. 예를 들어 ‘갔다가 성산일출봉’에서 ‘성산’을 별도 목적지로 추가하지 않습니다.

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
| `plan` | 조건 저장까지 마친 결과를 `outcome`에 기록합니다. 저장 전 조건 변경은 `CANDIDATE_SET_STALE`, 권한 상실은 `BOARD_FORBIDDEN`으로 표시합니다. 입력 후보 수는 `candidate_count`입니다. `NO_TEXT`는 설명이 없는 경우, `AI_DISABLED`는 모델이 꺼진 경우입니다. |
| `INTERPRET` → `validate` | 시도별 모델·토큰과 `proposed_count`, `accepted_count`를 확인합니다. 카테고리 기본값과 사용자 수정은 이 수에 포함하지 않습니다. |
| `validate` | `proposed_must_visit`이 0이면 그 응답에 필수 방문 제안이 없었습니다. 제안보다 `accepted_must_visit`이 작으면 검증에서 제외됐습니다. 폐기 사유는 전체 조건 기준으로 `rejected_missing_card`, `rejected_evidence`, `rejected_range`, `rejected_duplicate`, `rejected_schema`에 집계합니다. 정상적인 빈 배열은 0건으로 기록합니다. JSON이 잘리거나 최상위 구조가 잘못되면 건수를 생략하며 `INVALID_OUTPUT`과 재시도 기록을 확인할 수 있습니다. 배열 안의 항목이 스키마를 위반하면 전체 제안 수를 `rejected_schema`에 기록합니다. |
| `itinerary` → `solver` → `explain` | `active_constraint_count`는 솔버에 전달한 명시 조건 수입니다. `visited_count`와 `excluded_count`, `excluded_no_location_count` 등으로 방문과 제외를 구분합니다. 경로를 구하지 못하면 `itinerary`에 `ROUTING_UNAVAILABLE`이 남고 솔버 단계에 도달하지 않습니다. |

유형별 건수와 폐기 사유는 요청 단위 집계입니다. 여러 카드 중 특정 카드가 빠진 이유는 같은 입력을 합성 사례로 재현해 확인합니다.

로컬에서 다음 명령으로 브라우저 응답 헤더 연결, 검증·솔버 집계, 원문 차단과 수신기 오류 처리를 검사합니다.

```powershell
.\mvnw.cmd "-Dtest=AiTracingConfigTest,AiTracingTest,ArrangementClassifierTest,ArrangementIntegrationTest,ConstraintInterpreterTest,ConstraintIntegrationTest,ItineraryIntegrationTest,SwaggerIntegrationTest" test
```

## A0 일정 생성과 독립 채점 (WBS 6.1)

JDK 21에서 `Backend/`를 작업 폴더로 두고 다음 명령을 실행합니다. DB, OSRM, AI 키 없이 [고정 입력](src/test/resources/planner/a0-jeju.json)을 사용합니다.

```powershell
.\mvnw.cmd "-Dtest=A0PlannerTest,PlanScorerTest" test
Get-Content -Raw -Encoding UTF8 target/a0-preview.json
```

첫날은 101번 카드에 09시 20분부터 10시 20분까지 머무릅니다. 다음 장소까지 15분이 걸리고 두 번째 영업 구간이 시작되는 11시까지 기다립니다. 둘째 날에는 103번 카드를 방문합니다. 숙소 복귀를 포함한 이동시간은 105분입니다. 미배정 3건은 종일 휴무, 위치 누락, 운영시간과 활동시간 불일치로 나뉩니다.

| 입력과 결과 | 처리 방식 |
| --- | --- |
| [Trip](src/main/java/com/travelcanvas/backend/model/service/planner/Trip.java) | 여행 시작일, 일수, 공통 활동시간, 숙소 장소 ID, 카드 ID·카테고리·장소·날짜별 운영 구간, 방향별 이동시간(분)을 받습니다. 같은 장소 간 이동은 0분입니다. 휴무일은 빈 배열로 지정하고 날짜나 경로가 누락되면 입력 오류로 처리합니다. |
| [A0Planner](src/main/java/com/travelcanvas/backend/model/service/planner/A0Planner.java) | 숙소 카드를 거부하고 위치 없는 카드는 `NO_LOCATION`으로 분리합니다. Timefold 2.9.0이 하루별 방문 목록을 계산합니다. 평가 재현을 위해 시드 42, 지역 탐색 최대 100단계 또는 이동 검토 10,000회를 사용합니다. 최적해를 보장하지는 않습니다. |
| [PlanScorer](src/main/java/com/travelcanvas/backend/model/service/eval/PlanScorer.java) | 원본 입력과 결과로 구간별 이동시간, 체류시간, 운영시간, 숙소 복귀 시각, 카드 중복·누락을 검사합니다. 솔버가 보고한 점수를 사용하지 않습니다. 미배정 사유 일치 건수는 시간 위반과 따로 기록합니다. |

**개발용 점수 기준**은 팀 검토 전 임시값입니다. [체류시간](src/main/java/com/travelcanvas/backend/model/service/constraint/CategoryRules.java)은 관광지와 음식·카페 60분, 체험 90분, 쇼핑 45분, 기타 30분입니다. 방문은 한 운영 구간 안에 끝나야 하고 숙소 복귀까지 하루 활동시간 안에 들어야 합니다. A0는 이름·설명과 해석 조건을 받지 않아 필수 후보 벌점은 0입니다.

위치가 있는 후보를 최대한 많이 방문한 뒤 이동시간을 줄이도록 미배정 1건에 여행 전체 활동시간(분)보다 1점 큰 벌점을 둡니다. 예시에서는 2일 × 300분에 1을 더한 601점입니다. 위치 없는 105번은 솔버에 넣지 않습니다. 나머지 미배정 2건과 이동 105분을 합쳐 `hard=0, medium=0, soft=-1307`이 됩니다.

솔버가 정한 방문 시각을 유지하면서 숙소 출발부터 복귀까지 빈 구간을 확인합니다. 운영시간과 양방향 이동을 고려해 추가 이동이 가장 적은 후보부터 한 장씩 넣고 다시 검사합니다. 여행 내내 휴무면 `CLOSED`, 활동시간과 겹치는 운영 구간에 체류시간이 들어가지 않으면 `WINDOW_CONFLICT`, 기존 방문 시각을 유지하며 넣을 수 없으면 `NO_TIME`입니다. 채점기도 별도로 삽입 가능성을 확인합니다.

## 개발자 벤치마크 (F17)

[제주 DEV 20개](eval/datasets/dev/README.md)의 입력과 정답은 교차 검수 전 초안입니다. A1·A4 프롬프트도 검수 전입니다.
회원 보드를 입력으로 받지 않습니다. 일반 회원과 개발자의 여행 보드는 모두 `REAL_USER`입니다.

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
| GET /catalog | DEV 시나리오와 방식, 활성화 상태, 제공자, 모델, 단가 가정, 앱 잔여액 |
| POST /runs | 202로 접수한 실행을 반환합니다. 새 요청은 UUID를 만들고 통신 재시도에는 같은 requestId를 보냅니다. |
| GET /runs | 최근 실행부터 항목별 상태와 방식별 summary |
| GET /runs/{id} | 실행 한 건의 진행 상황과 비용, 실패 사유, traceId와 링크. 없으면 404 |
| GET /runs/{id}/csv | 같은 실행의 저장된 행을 UTF-8 CSV로 다운로드. 없으면 404 |

```json
{"requestId":"49bf7e80-cfa2-437f-b22f-501e45115503","scenarioIds":["dev01"],"methods":["A4","A2"],"mode":"FIXED","provider":"GMS","estimatedCost":0}
```

- `FIXED`는 미리 작성한 응답을 검증합니다. `LIVE`는 활성화된 제공자만 사용합니다. 실모델 견적은 기획 10.2의 토큰 가정으로 계산합니다. 시나리오마다 선택한 방식의 `estimates`를 더하고 A4 또는 A2가 있으면 INTERPRET를 한 번 더합니다. G1은 한 묶음 가정이어서 여러 묶음이면 늘어납니다. 실제 상한 검사는 각 요청의 입력 크기와 최대 출력으로 예약하며 사용량 미확인 시 유지합니다.
- 선택·제공자·견적 오류는 400, 다른 실행 중이면 409입니다. 중단 사유와 미실행 행을 보존합니다. 이미 접수된 ID는 같은 실행을 반환합니다. 실행이 끊기면 완료 행은 유지하고 진행 중이던 비용은 장부에서 복원하며 자동 재결제하지 않습니다.
- 웹과 CLI는 같은 DB와 지속되는 `eval/` 디렉터리를 사용해야 합니다. `benchmark.directory`로 경로를 지정할 수 있습니다. 단일 공유 파일 시스템에서 쓰기 잠금과 원자적 교체가 필요합니다. 실행 이력 `.runs/`는 로컬 보존 대상이며 Git에서 제외합니다. 파일을 삭제하거나 새로 복제한 환경은 기존 이력이 화면에 자동으로 나타나지 않습니다.

### CLI와 재현

JDK 21과 개발 DB를 준비하고 Backend 루트에서 실행합니다. 저장소 밖에서 패키지를 실행하면 빌드에 사용한 40자리 `GIT_COMMIT`을 제공합니다.
아래 예시는 GMS 설정에서 고정 응답만 사용합니다. 실제 호출은 화면 또는 별도 명령에서 명시적으로 시작합니다.

```powershell
.\mvnw.cmd clean verify
$jar = (Get-ChildItem target/*.jar | Select-Object -First 1).FullName
$run = [guid]::NewGuid()
$cli = @('-jar', $jar, '--spring.main.web-application-type=none')
$selection = @("--run-id=$run", '--scenarios=dev01,dev02,dev03', '--methods=G0,G1,A0,A1,A4,A2', '--provider=GMS')
java @cli --benchmark=quote --mode=LIVE @selection
java @cli --benchmark=run --mode=FIXED @selection
java @cli --benchmark=run --mode=REPLAY "--run-id=$([guid]::NewGuid())" "--replay-of=$run" '--scenarios=dev01,dev02,dev03' '--methods=G0,A0,A2' --provider=GMS
```

- `quote`는 모델을 부르지 않습니다. `run`의 `LIVE`는 새 UUID를 사용해야 합니다. DEV는 1회입니다. A4가 공유 해석을 저장한 뒤 계획을 호출합니다. A2 단독 실행도 해석을 한 번 생성합니다. A1과 A4의 계획은 보정 없이 검사합니다. A0와 G0는 모델을 쓰지 않습니다.
- `eval/interpretations/{실행 ID}/{시나리오}-1.json`에는 검증된 조건과 원본 입력·해석 해시를 둡니다. 재생은 원본 DEV CSV에서 실행 ID와 해당 시나리오의 실행 여부를 검사합니다. A2는 해석 파일도 필요합니다. G0와 A0는 고정 입력을 사용합니다. 기존 CSV의 실행 ID로 새 실행을 만들 수 없습니다. 재생에서도 Langfuse가 활성화되어 있으면 새 단계와 점수를 전송합니다.
- `eval/results/{실행 ID}.csv`의 빈 지표는 적용 대상이 아니거나 분모·표본이 부족한 경우입니다. `COMPLETED`는 채점 완료를 나타내며 강한 위반은 `feasible`과 `violation_*`에서 봅니다. `CONFLICT`는 실행 불가능으로 세며 호출 실패와 미실행은 별도 집계합니다. `phases`는 용도, 입력·출력 토큰, 장부액, 지연 ms, 상태, 프롬프트 해시 순입니다. 공유 해석은 실제 요청 행에만 비용을 더하고 `interpretation_trace_id`로 연결합니다.
- `summary_*`는 같은 방식의 분자·분모 합계로 계산한 비율과 실행 상태별 건수입니다. 품질은 측정값이 남은 실패 행도 포함합니다. 총액에 실패·미정산 예약을 포함하고 평균 단가는 완료 행에서 구합니다. p50·p95는 완료 2건부터 최근접 순위를 사용하며 계획 단계 지연도 따로 계산합니다. 같은 시나리오의 차이를 2,000회 복원 추출한 95% 구간이 0을 포함하면 차이 확인 안 됨으로 읽습니다. 표본 1개에는 구간이 없습니다.
- 점수 전송 실패 시에도 CSV가 남습니다. `java @cli --benchmark=resend "--run-id=$run"`은 실패한 행의 점수를 동일 ID로 재전송하고, 상세 링크만 누락된 경우 링크만 다시 조회합니다. `SENT`는 요청 성공입니다. Python 3.11에서 `python eval/verify_cloud.py $run`으로 실제 단계·점수를 재조회합니다. `--trace`로 일부만 다시 조회할 수 있습니다. 마지막 숫자 목록은 장부 지연에서 Cloud 생성 시간을 뺀 ms입니다. 장부에는 검증 시간이 포함됩니다.

### DEV 파일럿 연동 점검

2026-12-22에 `4cf55a5`에서 dev01·02·03을 한 번씩 시도했습니다. 정답·프롬프트 검수 전이며 방식별 우위나 최종 성능을 판정하지 않습니다.

- [고정 응답](eval/results/f6b4624d-9c3c-49b8-8d84-a6ed0e583b5b.csv)에서 18개를 채점하고 Cloud 단계 72개와 점수 150개를 확인했습니다.
- [GMS 파일럿](eval/results/1b898e63-e31f-45b0-947f-5730b48f32f9.csv)은 18개 중 15개 채점 완료, 1개 실패, 2개 미실행입니다. dev03 A1이 근거에 없는 체류시간과 시간대를 제안했습니다. 근거 탈락률 2/9가 5%를 넘어 해당 행을 실패로 기록하고 A4·A2 전에 중단했습니다. Cloud에서 16개 트레이스의 67단계와 점수 142개를 재조회했습니다. 점수 이름과 값이 CSV와 일치했습니다.
- [무료 재생](eval/results/2dcda7f5-e865-44cb-b348-fd1c85c0dc32.csv)은 [저장한 해석](eval/interpretations/1b898e63-e31f-45b0-947f-5730b48f32f9)이 있는 dev01·02의 G0·A0·A2만 실행했습니다. 정리 지표와 일정 해시가 원본과 일치했습니다. Cloud의 20단계와 점수 46개도 대조했습니다.
- 초기 연동용 고정 응답 [A0](eval/results/f9a239dc-0a4a-4913-93cc-06384bba4e2e.csv)와 [A0·A2](eval/results/41c5a6ba-8ed5-4d62-bacf-0a1ec00b5f6d.csv)는 구현 도중의 기록입니다. 후자의 해석에는 무결성 확인용 해시가 없어 재생 시 위 고정 응답 실행을 사용합니다.

| GMS gpt-4o-mini | 호출 | 입력 토큰 | 출력 토큰 | 추정 크레딧 |
| --- | --- | --- | --- | --- |
| G1 정리 | 4 | 5,151 | 606 | 11.3625 |
| A1 해석과 계획 | 3 | 6,942 | 1,153 | 17.331 |
| A4·A2 공유 해석 | 2 | 2,121 | 144 | 4.0455 |
| A4 계획 | 2 | 2,879 | 447 | 7.0005 |
| 파일럿 합계 | 11 | 17,093 | 2,350 | 39.7395 |

모델 응답의 토큰 수와 기획 단가로 추정한 금액입니다. G0·A0 및 해석을 재사용한 A2의 추가 호출은 0건입니다. 실패 행에 청구될 수 있는 6.96도 포함했습니다. 유료 후속 평가는 진행하지 않았습니다.

## 이전 일정 고정 응답 검사 (F17)

JDK 21에서 이 저장소 루트의 PowerShell로 실행합니다. [고정 응답 예시](eval/datasets/plan-smoke.json)는 팀이 만든 두 여행으로 구성됩니다. A0는 카테고리 기본값으로 계산하고 A2는 미리 적어 둔 모델 응답을 실제 조건 검증기에 통과시킨 뒤 계산합니다. 두 방식 모두 Timefold와 독립 채점기를 사용합니다. GMS·OpenAI 호출과 운영 DB 접속은 없습니다. 일반 `clean verify`는 결과 파일을 만들지 않습니다.

```powershell
.\mvnw.cmd "-Dtest=PlanEvaluation" test
```

콘솔 마지막의 `Plan evaluation (FIXED)` 줄에서 CSV 경로를 확인합니다. 실행 ID를 정하지 않으면 새 ID가 발급됩니다. 아래 예시는 동일한 입력으로 두 번씩 계산한 뒤 저장된 해석을 재사용합니다.

```powershell
.\mvnw.cmd "-Dtest=PlanEvaluation" "-Deval.runId=my-test" "-Deval.repeat=2" test
.\mvnw.cmd "-Dtest=PlanEvaluation" "-Deval.methods=A2" "-Deval.replay=my-test" "-Deval.repeat=2" test
Import-Csv .\eval\results\my-test.csv | Format-Table scenario_id, repetition, method, status, feasible, visited, condition_satisfaction
```

| 옵션 | 기본값과 의미 |
| --- | --- |
| `eval.dataset` | `plan-smoke`. `eval/datasets/{이름}.json`의 `dataOrigin`은 `TEAM_SYNTHETIC`이어야 합니다. |
| `eval.methods`, `eval.scenarios` | 기본은 `A0,A2`와 전체 시나리오입니다. `"-Deval.scenarios=short-morning,clear-day"`처럼 선택합니다. |
| `eval.repeat`, `eval.runId` | 1회, 자동 발급. 같은 실행 ID는 다시 쓸 수 없습니다. 파일명과 시나리오 ID는 영숫자로 시작하는 영숫자·하이픈·밑줄 1~64자입니다. |
| `eval.replay` | 원본 실행 ID입니다. 데이터셋과 저장된 JSON의 해시, 시나리오와 반복 번호가 일치해야 합니다. A2가 해석 단계를 건너뜁니다. |
| `eval.purpose` | 고정 응답은 `DEV`만 허용합니다. `execution_mode=FIXED`는 실제 모델 성능·비용·응답 시간 집계에서 제외합니다. |
| `eval.langfuse` | 기본은 `false`입니다. `"-Deval.langfuse=true"`일 때만 위의 Langfuse 환경 변수 또는 로컬 `.env`를 읽습니다. 키와 리전이 유효하면 팀 합성 입력·고정 응답도 전송될 수 있습니다. |

### 결과 읽기

- `eval/results/{실행 ID}.csv`의 한 행은 시나리오·반복·방식 한 번입니다. `git_commit`과 `git_dirty`, 데이터셋·프롬프트·기준 파일(`standards_hash`)·일정 계산 및 채점 코드(`method_hash`)의 해시를 함께 봅니다. 모델을 쓰지 않은 행은 `model=NONE`입니다.
- A2가 포함되면 `eval/interpretations/{실행 ID}/conditions.json`에 검증된 명시 조건과 건수를 저장합니다. 카드 설명과 근거 구간, 카테고리 기본값은 제외합니다. `interpretations_hash`로 해당 파일을, `schedule_hash`로 방문 순서·시각·이동·제외 결과가 같은지 확인합니다. CSV는 마지막에 생성됩니다.
- `feasible`은 독립 채점에서 강한 제약 위반이 없는지 나타냅니다. `CONFLICT`는 일정 생성에 실패한 시도로 세고 `feasible=false`와 충돌 조건 번호를 남깁니다. 일정이 필요한 측정값과 분모가 0인 비율은 빈칸입니다.
- `short-morning`에서 A0는 한 곳을 방문합니다. A2는 체류 120분과 왕복 30분이 오전 2시간을 넘겨 해당 장소를 뺍니다. 이때 `feasible=true`이고 `condition_satisfaction=0`입니다. `clear-day`에서 A2는 맑은 둘째 날에 방문해 조건을 충족합니다.
- `condition_satisfaction`은 전달된 명시 조건 중 지킨 비율입니다. 제외 요청은 실제 제외, 선후 관계는 두 장소를 순서대로 방문해야 충족합니다. `unsupported_evidence_rate`는 모델 제안 중 근거 검사에서 탈락한 비율이며 참조 누락은 별도로 취급합니다. `travel_ratio`는 같은 시나리오·반복의 실행 가능한 일정 중 최소 이동시간과 비교합니다.
- `plan_ms`는 계획 계산만, `total_ms`는 해석과 계획의 합을 기록합니다. 채점·파일 저장·점수 전송은 제외합니다. 고정 응답 비용은 0입니다. 정답 라벨을 사용하는 선호 반영률과 해석 F1은 이 시험에서 측정하지 않습니다.
- Langfuse를 켜면 `plan-eval-fixed` 트레이스에 방식과 실행 ID를 넣습니다. CSV의 `trace_id`로 조회합니다. CSV 저장 후 실행 가능 여부와 계산 가능한 조건 충족률을 전송합니다. 근거 없는 조건 비율은 새로 해석한 트레이스에만 전송합니다. 재생 CSV에는 원래 해석 지표와 출처를 남기므로 해석 품질을 집계할 때는 `replay_of`가 빈 행만 사용합니다. 전송 실패 시에도 CSV는 유지합니다.

## 카카오 설정

`local,kakao` 프로필은 `KAKAO_CLIENT_ID`와 `KAKAO_CLIENT_SECRET`을 환경 변수에서 읽습니다. Swagger도 열려면 `local,swagger,kakao`를 사용합니다. 카카오 개발자 앱에서 카카오 로그인을 켜고, REST API 키의 클라이언트 시크릿과 `profile_nickname` 동의 항목을 설정합니다. 브라우저가 사용하는 주소의 `/login/oauth2/code/kakao`를 리다이렉트 URI로 등록합니다. [카카오 로그인 설정](https://developers.kakao.com/docs/latest/ko/kakaologin/prerequisite)

1. 프런트는 브라우저를 `GET /oauth2/authorization/kakao`로 이동시킵니다. 같은 출처에서 개발할 때는 `/api`, `/oauth2`, `/login/oauth2`를 백엔드로 프록시합니다.
2. `GET /login/oauth2/code/kakao`가 성공하면 앱의 `/login`으로 돌아옵니다. 카카오가 거절했거나 콜백에 실패하면 `/login?error=oauth`로 이동합니다.
3. 프런트는 `GET /api/v1/me`에서 로그인 방식, 닉네임, `onboarded`를 확인합니다. 첫 카카오 로그인에서 받은 닉네임은 기본값으로 표시할 수 있습니다. 닉네임이 없는 경우 빈 문자열을 반환합니다.
4. `onboarded`가 `false`이면 CSRF 토큰을 새로 받고 `POST /api/v1/me/onboarding`에 `{ "nickname": "제주친구" }`를 보냅니다. 가입 완료 응답을 받은 뒤 보드 화면 또는 같은 탭에 보관한 내부 초대 경로로 이동합니다.

닉네임 확인 전에는 보호 API가 `403 ERR_ONBOARDING_REQUIRED`를 반환합니다. 카카오 토큰은 콜백에서 사용자 정보를 가져올 때 사용하고, 앱 세션에는 내부 사용자 식별자를 사용합니다.

탈퇴 후 [카카오 연결 해제](https://developers.kakao.com/docs/ko/kakaologin/rest-api#unlink)를 요청하려면 서버 환경 변수 `KAKAO_ADMIN_KEY`에 서비스 앱 어드민 키를 설정합니다. 프런트에는 전달하지 않습니다. 키가 없거나 외부 요청이 실패하면 실패 사실만 기록하며 앱 탈퇴와 접근 차단은 유지됩니다.
