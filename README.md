# 편리한 가계부 (MONEYNOTE)

MONEYNOTE는 개인의 수입, 지출과 자산을 한곳에서 확인할 수 있도록 개발하는 Android 가계부 앱이다.

- 저장소 `heforgor/MONEYNOTE`
- 앱 패키지 `com.heforgor.moneynote`
- Kotlin, Jetpack Compose, Material 3, Gradle Wrapper 사용

하단 메뉴는 가계부, 통계, 자산, 더보기로 구성한다. 선택된 메뉴와 지출은 빨간색, 수입은 파란색, 선택되지 않은 메뉴는 회색으로 표시한다. 시스템 라이트 및 다크 모드를 따르며 평면 영역과 구분선 중심으로 화면을 구성한다.

## 설치 및 업데이트

정식 게시 후 [GitHub Releases](https://github.com/heforgor/MONEYNOTE/releases)에서 `MONEYNOTE-<버전>.apk`와 SHA-256 파일을 받을 수 있다. Obtainium에 `https://github.com/heforgor/MONEYNOTE`를 등록하면 접근 가능한 정식 릴리스를 추적할 수 있다. 기존 정식판은 같은 서명 키의 새 APK로 업데이트한다.

디버그판에서 전환하는 경우 먼저 가계부 데이터를 백업한다. 서명이 달라 덮어쓸 수 없으며 앱을 제거하면 내부 데이터가 삭제된다. 설치·전환 절차는 [출시 가이드](RELEASE_GUIDE.md)를 참고한다.

[개발 상태](DEVELOPMENT_STATUS.md) · [명령어 가이드](COMMAND_GUIDE.md)
