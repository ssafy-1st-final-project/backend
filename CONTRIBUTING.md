# Backend 기여 가이드

이슈를 맡고 작업 브랜치에서 변경한 뒤, GitHub PR로 기본 브랜치 `master`에 반영합니다.
Java, API, MyBatis SQL을 바꿀 때는 [백엔드 코딩 컨벤션](CONVENTIONS.md)을 따릅니다.

## 이슈 작성

- 기능 추가·개선, 버그 수정, 두 저장소에 걸친 작업은 이슈를 만들고 Assignee에서 담당자를 지정합니다.
- 기능 이슈에는 목표, 작업 범위, 확인할 수 있는 완료 조건을 적습니다. 버그 이슈에는 발생 환경, 재현 절차, 실제 결과, 기대 결과를 적습니다.
- 작은 오타나 문서 링크 수정은 작업 브랜치와 PR만으로 진행할 수 있습니다.

이슈 템플릿은 [기능 추가·개선](.github/ISSUE_TEMPLATE/feature.md)과 [버그 수정](.github/ISSUE_TEMPLATE/bug.md)을 사용합니다.

## 브랜치

`<type>/<이슈번호>-<짧은-영문-설명>`으로 이름을 짓습니다. 설명에는 영문 소문자와 하이픈을 씁니다. 작은 문서 수정은 `docs/fix-readme-link`처럼 이름을 짓습니다.

```bash
git fetch origin
git switch -c feat/12-kakao-login origin/master
```

## 커밋과 PR 제목

`<type>: <변경 요약>`으로 작성합니다. 한국어 요약에는 바뀐 동작이나 결과를 한 줄로 적습니다. PR 제목은 PR 전체의 변경을 요약합니다.

| 타입 | 쓰는 경우 | 예시 |
| --- | --- | --- |
| `feat` | 기능 추가 또는 동작 변경 | `feat: 카카오 로그인 연동` |
| `fix` | 잘못된 동작 수정 | `fix: 세션 만료 후 로그인 화면으로 이동` |
| `refactor` | 동작을 유지하면서 코드 구조 개선 | `refactor: 로그인 응답 변환 로직 정리` |
| `docs` | 문서 변경 | `docs: 로컬 로그인 설정 안내 추가` |
| `test` | 테스트만 추가하거나 수정 | `test: 로그인 실패 경로 검증` |
| `chore` | 의존성·도구·저장소 설정 변경 | `chore: GitLab 동기화 설정 정리` |

한 커밋에는 같은 목적의 변경을 묶습니다. 기능과 그 기능을 검증하는 테스트는 한 커밋에 넣어도 됩니다. 변경 이유나 호환성 정보를 덧붙일 때는 제목 다음에 빈 줄을 두고 본문에 적습니다.

```bash
git commit -m "feat: 카카오 로그인 API 구현"
git push -u origin feat/12-kakao-login
```

## PR과 병합

1. 변경을 검증하고 커밋한 뒤 작업 브랜치를 GitHub에 푸시합니다.
2. `master`를 대상으로 PR을 엽니다. [PR 템플릿](.github/pull_request_template.md)에 변경 이유, 주요 변경, 실제 검증 결과, 관련 이슈를 적습니다.
3. PR 작성자가 검증 결과를 확인합니다. PR 자동 검사가 설정된 경우 통과 여부도 확인합니다. GitHub에서 **Create a merge commit**으로 병합해 작업 커밋 SHA를 보존합니다.
4. 작업 브랜치를 삭제하고 이슈 완료 여부를 확인합니다. GitHub Actions에서 `Sync master to SSAFY GitLab`이 성공했는지 확인합니다.

같은 저장소의 이슈가 이 PR로 완료되면 본문에 `Closes #12`를 적습니다. 두 저장소의 작업이 함께 필요하면 양쪽 PR과 대표 이슈를 서로 연결하고, 병합 순서와 연동 검증 방법을 적습니다. 두 PR이 병합되고 연동 검증도 끝났을 때 대표 이슈를 닫습니다.

공유된 `master`의 변경을 되돌릴 때는 revert PR을 열고 사유와 검증 결과를 적습니다.

## 검증 기준

코드를 변경했다면 프로젝트 루트에서 `./mvnw clean verify`를 실행합니다. Windows PowerShell에서는 `.\mvnw.cmd clean verify`를 실행합니다.

API 변경은 바뀐 요청·응답과 오류 처리, 기존 클라이언트에 미치는 영향을 확인합니다. DB 변경은 마이그레이션의 적용 순서를 확인합니다.

## PR 작성 예시

**feat: 카카오 로그인 API 구현**

- **변경 이유와 내용** 카카오 로그인 콜백을 처리하고 `GET /api/v1/me`에서 가입 진행 상태를 반환합니다.
- **검증 결과 예시** `./mvnw clean verify` 통과. 콜백 성공 시 세션 생성, 실패 시 로그인 화면으로 이동하는 흐름을 확인했습니다.
- **관련 이슈** `Closes #12`
