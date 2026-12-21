# MONEYNOTE 명령어 사용 가이드

사용자용 복사·실행 안내. Codex 요청과 Terminal 명령은 구분한다. AI의 규칙은 [AGENTS.md](AGENTS.md), 최초 출시 설정·예외 대응은 [RELEASE_GUIDE.md](RELEASE_GUIDE.md). 이 문서는 자동 실행되지 않는다. 대괄호 안 예시는 실제 요청으로 바꾼다.

## 1. Codex에 보내는 명령어

### 새 채팅에서 개발 이어가기

```text
AGENTS.md의 지침을 준수하고 DEVELOPMENT_STATUS.md에서 현재 상태를 확인해. 기존 로컬 변경사항을 보존하고 다음 요청에 필요한 파일만 읽어.
```

### 오류 수정

```text
[오류 메시지 또는 첨부한 로그]의 실제 원인을 확인하고 필요한 부분만 수정해. 이미 완료한 수정과 검증을 반복하지 마. 기존 기능을 삭제하거나 검증을 약화해 오류를 숨기지 마. 수행한 검증과 미검증 항목을 구분해 보고해. 버전 변경, 커밋·푸시, 신규 출시는 하지 마.
```

### GitHub Actions 오류 수정

```text
[실패한 GitHub Actions 실행 링크첨부]의 실제 실패 로그를 확인해. 앱 코드 오류, 오래된 테스트, 테스트 환경 오류를 구분하여 실패한 항목만 수정해. 테스트 삭제·skip·검증 약화로 통과시키지 마. 필요한 컴파일 및 대상 검증만 수행하고 DEVELOPMENT_STATUS.md를 갱신해. 버전 변경, APK 재빌드, 커밋·푸시 및 신규 출시는 하지 마.
```

### 개발 내용만 GitHub에 저장 (출시하지 않음)

```text
이번 작업의 변경사항만 검토하여 목적에 맞는 커밋 메시지로 현재 개발 브랜치에 커밋·푸시해. 무관한 변경, 개인 데이터, 서명키 및 임시 파일은 포함하지 마. 기존 검증을 반복하지 말고 자동 실행된 GitHub Actions 링크를 제공해. 버전 변경, Release 빌드, 태그 생성, 신규 출시는 하지 마.
```

## 2. 일반 개발 저장 (출시 없음)
1. Codex 작업의 Keep All 및 저장 후 변경사항·검증 결과를 확인한다.
2. `Alt + 0` → 변경 파일 선택 → 커밋 메시지 입력 → Commit(로컬 (저장) 또는 Commit and Push(GitHub 저장). 여러 작업을 로컬에서 각각 커밋하고 나중에 함께 Push해도 된다.Ctrl + Shift + K)
3. 푸시 후 [GitHub Actions](https://github.com/Heforgor/MONEYNOTE/actions)에서 해당 커밋의 최신 Android CI를 열고 `build-and-test`와 `release-smoke-test` 결과를 확인한다. 실패 시 해당 로그를 위 Codex 오류 수정 명령으로 전달하고 수정 후 다시 커밋·푸시한다.
일반 저장은 버전 변경·Release APK 빌드·태그 생성·정식 게시와 별개다. 커밋 메시지는 변경 설명이며 명령어가 아니다. 개인 데이터·키·토큰·무관한 변경 포함 금지. Codex 추론 수준은 단순 커밋 Low, 오류 수정은 난도에 따라 Low~Medium 이상.

### 에뮬레이터와 실기기 테스트

Android Studio에서 Debug 실행 전 기기 선택기가 에뮬레이터를 가리키는지 확인한다. 실제 휴대폰에서는 [출시 가이드의 로컬 후보 빌드](RELEASE_GUIDE.md#빌드와-게시)에서 `-Publish` 없이 생성한 정식 서명 APK만 테스트한다. 설치된 앱과 후보의 패키지명 및 서명 인증서를 확인하고, 불일치하면 설치를 중단한다.

### PC 가계부 로컬 웹 미리보기

프로젝트 루트의 PowerShell에서 실행한다.

```powershell
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\tools\pc-preview.ps1
```

브라우저에서 [http://127.0.0.1:8765/](http://127.0.0.1:8765/)를 연다. 정식 앱의 PC 화면 파일을 그대로 사용하며, 로그인 없이 가상 거래로 일일·달력·통계와 거래 입력을 확인할 수 있다. 휴대폰 연결이나 APK 빌드는 필요 없다. 입력 내역은 미리보기 서버의 메모리에만 남고, `Ctrl+C`로 종료하면 초기화된다. 포트가 사용 중이면 `-Port 8766`을 추가하고 접속 주소의 포트도 바꾼다.

## 3. Terminal 직접 출시 (기본, Codex 불필요)
Android Studio `Alt + F12`, 프로젝트 루트 PowerShell에서 실행한다.

```powershell
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\release.ps1 -Publish
```

버전 생략 시 최신 정식 버전의 패치 번호 +1. 특정 버전이 필요하면 `-Version <버전>`을 실제 숫자로 바꿔 추가한다. 초기 설정/검증 전용/실패 복구는 RELEASE_GUIDE.md 참조.

### 출시 순서
1. Keep All 및 저장, 변경사항·필요 검증 확인.
2. 커밋·푸시하여 로컬 HEAD와 원격을 일치시키고 작업 트리를 깨끗하게 유지.
3. 해당 main 커밋의 최신 Android CI 시도에서 두 필수 Job이 모두 성공했는지 확인한다. 재실행이 필요하면 전체 Job을 재실행한다.
4. 위 Terminal 명령 실행. 일치하는 서명 후보를 재사용하거나 필요한 Release 빌드를 수행한다.
5. 스크립트가 안내하는 후보 APK를 기존 앱 위에 설치해 동일 서명 업데이트, 기존 거래·잔액·설정 보존과 주요 기능을 실기기에서 확인한다. 기존 앱을 삭제해서 설치하지 않는다.
6. 검증에 성공한 경우에만 스크립트가 제시한 정확한 출시 태그를 입력해 게시 승인한다. 실패 시 승인하지 않고 로그를 확인한다.
7. [GitHub Releases](https://github.com/Heforgor/MONEYNOTE/releases)와 Obtainium에서 신규 버전을 확인한다. 게시 후 스크립트의 문서 정리 결과를 확인하고 필요한 후속 커밋·푸시를 별도 승인한다.

직접 실행 자체는 Codex 사용량을 소모하지 않는다. 오류 분석을 AI에 요청하면 사용량이 소모된다. README는 사용자가 관리하며 정식 게시 성공 후 지정된 출시 정보 한 줄만 갱신한다.

### Codex를 통한 출시 (보조 방법)
```text
출시해줘.
```
특정 버전이 필요하면 실제 버전 번호를 포함해 요청한다. 기존 release.ps1과 동일한 CI·실기기·최종 승인 절차를 사용한다.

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
| GitHub 자동 검증 | [Actions](https://github.com/Heforgor/MONEYNOTE/actions) |
| 정식 출시 | [Releases](https://github.com/Heforgor/MONEYNOTE/releases) |
| 저장소 | [MONEYNOTE](https://github.com/Heforgor/MONEYNOTE) |

[개발 상태](DEVELOPMENT_STATUS.md) · [출시 가이드](RELEASE_GUIDE.md)
