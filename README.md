# 편리한 가계부 (MONEYNOTE)

MONEYNOTE는 개인의 수입, 지출과 자산을 한곳에서 확인할 수 있도록 개발하는 Android 가계부 앱이다.

- 저장소 `heforgor/MONEYNOTE`
- 앱 패키지 `com.heforgor.moneynote`
- Kotlin, Jetpack Compose, Material 3, Gradle Wrapper 사용

하단 메뉴는 가계부, 통계, 자산, 더보기로 구성한다. 선택된 메뉴와 지출은 빨간색, 수입은 파란색, 선택되지 않은 메뉴는 회색으로 표시한다. 시스템 라이트 및 다크 모드를 따르며 평면 영역과 구분선 중심으로 화면을 구성한다.

## PC 가계부

휴대폰의 **더보기 → PC 가계부 → 연결 시작**을 누른다. 같은 로컬 네트워크의 PC 브라우저에서 `http://moneynote.local:8080` 또는 휴대폰에 표시된 IP 주소를 열고, 5분 안에 4자리 일회용 인증번호를 입력한다. 이름 주소가 열리지 않으면 IP 주소를 사용한다. 알림을 활성화하고 Android 17에서는 로컬 네트워크 권한도 허용한다.

거래·자산·예산·메모 변경은 휴대폰의 기존 DB에 저장된다. PC 테마와 목록 간격은 브라우저에 저장된다. 로컬 HTTP 연결은 암호화되지 않으므로 신뢰할 수 있는 네트워크에서만 사용한다. 화면이 꺼지거나 다른 앱을 사용해도 연결이 유지된다. 휴대폰 화면이나 알림에서 연결을 종료할 수 있다. 네트워크 연결 변경 또는 세션 만료 시 서버가 종료된다.

## 설치 및 업데이트

정식 게시 후 [GitHub Releases](https://github.com/heforgor/MONEYNOTE/releases)에서 `MONEYNOTE-<버전>.apk`와 SHA-256 파일을 받을 수 있다. Obtainium에 `https://github.com/heforgor/MONEYNOTE`를 등록하면 접근 가능한 정식 릴리스를 추적할 수 있다. 기존 정식판은 같은 서명 키의 새 APK로 업데이트한다.

디버그판에서 전환하는 경우 먼저 가계부 데이터를 백업한다. 서명이 달라 덮어쓸 수 없으며 앱을 제거하면 내부 데이터가 삭제된다. 설치·전환 절차는 [출시 가이드](RELEASE_GUIDE.md)를 참고한다.

[개발 상태](DEVELOPMENT_STATUS.md) · [명령어 가이드](COMMAND_GUIDE.md)
