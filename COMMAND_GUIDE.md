# MONEYNOTE 명령어 사용 가이드

사용자용 복사·실행 안내. Codex 요청과 Terminal 명령은 구분한다. 편리한 가계부(MONEYNOTE) 전용 안내다. 로컬 프로젝트는 `C:\Users\user\MONEYNOTE`에 있다. AI의 규칙은 [AGENTS.md](AGENTS.md), 최초 출시 설정과 실패 대응은 [출시 가이드](RELEASE_GUIDE.md)에 있다. 이 문서는 자동 실행되지 않는다. 대괄호 안 예시는 실제 요청으로 바꾼다.

## 1. Codex에 보내는 명령어

### 새 채팅에서 개발 이어가기

```text
C:\Users\user\MONEYNOTE가 현재 Git 저장소 루트인지 먼저 확인해. 일치하지 않으면 중단하고 보고해. AGENTS.md의 지침을 준수하고 DEVELOPMENT_STATUS.md에서 현재 상태를 확인해. 기존 로컬 변경사항을 보존하고 다음 요청에 필요한 파일만 읽어.
```

### 오류 수정

```text
[오류 메시지 또는 첨부한 로그]의 실제 원인을 확인하고 필요한 부분만 수정해. 이미 완료한 수정과 검증을 반복하지 마. 기존 기능을 삭제하거나 검증을 약화해 오류를 숨기지 마. 수행한 검증과 미검증 항목을 구분해 보고해. 버전 변경, 커밋·푸시, 신규 출시는 하지 마.
```

### GitHub Actions 오류 수정

GitHub Actions 실패 로그를 첨부해 아래 요청을 사용한다.

```text
[실패한 GitHub Actions 실행 링크 첨부]의 실제 실패 로그를 확인해. 앱 코드 오류, 오래된 테스트, 테스트 환경 오류를 구분하여 실패한 항목만 수정해. 테스트 삭제·skip·검증 약화로 통과시키지 마. 필요한 컴파일 및 대상 검증만 수행하고 DEVELOPMENT_STATUS.md를 갱신해. 버전 변경, APK 재빌드, 커밋·푸시 및 신규 출시는 하지 마.
```

### 개발 내용만 GitHub에 저장 (출시하지 않음)

```text
이번 작업의 변경사항만 검토하여 목적에 맞는 커밋 메시지로 현재 개발 브랜치에 커밋·푸시해. 무관한 변경, 실제 거래·자산 데이터, 첨부 사진, 인증정보, 서명키 및 임시 파일은 포함하지 마. 기존 검증을 반복하지 마. GitHub Actions가 구성된 이후 자동 실행이 확인되면 실행 링크를 제공해. 버전 변경, Release 빌드, 태그 생성, 신규 출시는 하지 마.
```

## 2. 일반 개발 저장 (출시 없음)
1. Codex 작업의 Keep All 및 저장 후 변경사항·검증 결과를 확인한다.
2. `Alt + 0` → 변경 파일 선택 → 커밋 메시지 입력 → Commit(로컬 저장) 또는 Commit and Push(GitHub 저장). 여러 작업을 각각 로컬에 커밋하고 나중에 `Ctrl + Shift + K`로 함께 푸시해도 된다.
3. 푸시 후 [GitHub Actions](https://github.com/heforgor/MONEYNOTE/actions)의 Android CI 컴파일 및 가상 데이터 단위 테스트 결과를 확인한다. 실패 후 수정과 커밋·푸시는 별도로 요청한다.

일반 저장은 버전 변경·Release APK 빌드·태그 생성·정식 게시와 별개다. 커밋 메시지는 변경 설명이며 명령어가 아니다. 실제 금융정보·첨부 사진·키·토큰·무관한 변경 포함 금지. Codex 추론 수준은 단순 커밋 Low, 오류 수정은 난도에 따라 Low~Medium 이상.

## 3. Terminal 직접 출시

Android Studio `Alt + F12`로 Terminal을 열고 MONEYNOTE 루트의 PowerShell에서 실행한다.

```powershell
# 후보만 만들기
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\release.ps1 -Version 1.0.0
# 최초 정식 게시
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\release.ps1 -Version 1.0.0 -Publish
```

`-Publish`는 원격 main과 같은 깨끗한 로컬 커밋과 해당 커밋의 Android CI 성공을 요구한다. 출력된 후보 APK를 검증하고 정확한 태그를 입력해야 게시된다. 버전 생략 시 최초에는 `1.0.0`, 이후에는 최신 정식 버전의 패치 번호를 1 증가시킨다. 서명 백업·디버그판 전환·실패 복구는 [출시 가이드](RELEASE_GUIDE.md)를 참고한다.

Codex에는 버전을 명시해 게시를 요청할 수 있다. 동일한 검증과 명시적 게시 승인이 필요하다.

## 4. Android Studio 및 GitHub 확인 방법

| 작업 | 방법 |
|---|---|
| 프로젝트 파일 보기 | Alt + 1 |
| 파일 이름 검색 | Ctrl + Shift + N |
| 파일 내 검색 | Ctrl + F |
| 프로젝트 전체 검색 | Ctrl + Shift + F → 프로젝트 내 |
| 파일 저장 | Ctrl + S |
| 커밋 창 | Alt + 0 |
| 터미널 | Alt + F12 |
| GitHub 자동 검증 | [Actions](https://github.com/heforgor/MONEYNOTE/actions) |
| 정식 출시 | [Releases](https://github.com/heforgor/MONEYNOTE/releases) |
| 저장소 | [MONEYNOTE](https://github.com/heforgor/MONEYNOTE) |

관련 문서 — [DEVELOPMENT_STATUS.md](DEVELOPMENT_STATUS.md) 현재 상태 / `TEST_CHECKLIST.md` 검증 (사용 보류) / `CHANGELOG.md` 변경 이력 (사용 보류) / `release-notes/UNRELEASED.md` 다음 출시 노트 (사용 보류).
