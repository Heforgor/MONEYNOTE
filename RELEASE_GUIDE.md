# MONEYNOTE 출시 가이드

## 출시 전제

- 저장소는 `heforgor/MONEYNOTE`, 출시 브랜치는 `main`, APK 패키지는 `com.heforgor.moneynote`다.
- 최초 정식 버전은 `1.0.0`이며 `versionCode`는 기존 개발 빌드의 1보다 큰 2다. 스크립트는 최신 정식 버전의 패치를 기본으로 증가시키고 APK의 코드가 직전 정식판보다 큰지 검사한다.
- Android Studio JBR 또는 JDK 17 이상, Android SDK Platform 37과 Build-Tools 36.0.0, Git 및 저장소에 접근할 수 있는 GitHub CLI 계정이 필요하다. 도구 버전 기준은 [AGP 9.5 호환성 표](https://developer.android.com/build/releases/agp-9-5-0-release-notes)를 따른다.
- `android-ci.yml`은 main 푸시 및 PR에서 `build-and-test`가 기존 Robolectric 금융·Room·백업 테스트와 Android Lint를 실행한다. `release-smoke-test`는 빈 API 35 에뮬레이터에 임시 키로 서명한 R8 Release를 설치하고 앱 시작과 통계·자산·더보기 진입을 확인한다. 실패 시 Actions의 해당 Job 로그와 보존된 검사 보고서 또는 에뮬레이터 로그를 확인한다. 정식 서명과 실기기 테스트는 로컬에서 진행한다.

## 서명 키

기존 정식판이 있다면 그 키를 복구한다. 처음이며 서명 파일이 없는 경우에만 실행한다.

```powershell
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\release.ps1 -InitializeSigning
```

스크립트가 `.release-signing`에 전용 PKCS#12 키와 공개 인증서 지문을 저장한다. 비밀번호는 현재 Windows 계정의 DPAPI로 보호된다. Git, CI, 로그에는 키와 비밀번호를 올리지 않는다.

출시 전에 같은 키를 사용자만 접근할 수 있는 암호화 외부 저장소로 백업하고 복구 비밀번호는 별도의 비밀번호 관리자에 저장한다. DPAPI 파일만 복사하면 다른 PC나 Windows 계정에서 열 수 없다. 아래처럼 별도의 백업 암호로 PKCS#12를 다시 포장하면 동일한 개인 키와 인증서를 다른 PC에서도 사용할 수 있다. `X:\암호화저장소`는 실제 백업 폴더로 바꾼다.

```powershell
$backup = 'X:\암호화저장소\moneynote-release.p12'
if (Test-Path -LiteralPath $backup) { throw '백업 파일이 이미 있습니다.' }
$jdk = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { Join-Path $env:ProgramFiles 'Android\Android Studio\jbr' }
$keytool = Join-Path $jdk 'bin\keytool.exe'
$local = ConvertTo-SecureString (Get-Content -Raw .\.release-signing\password.dpapi).Trim()
$portable = Read-Host '별도 저장할 백업 비밀번호' -AsSecureString
try {
    $env:MONEYNOTE_SOURCE_PASS = [Net.NetworkCredential]::new('', $local).Password
    $env:MONEYNOTE_BACKUP_PASS = [Net.NetworkCredential]::new('', $portable).Password
    & $keytool -importkeystore -srckeystore .\.release-signing\moneynote-release.p12 -srcstoretype PKCS12 -srcalias moneynote-release -srcstorepass:env MONEYNOTE_SOURCE_PASS -destkeystore $backup -deststoretype PKCS12 -deststorepass:env MONEYNOTE_BACKUP_PASS -destkeypass:env MONEYNOTE_BACKUP_PASS
    if ($LASTEXITCODE -ne 0) { throw '서명 키 백업 실패' }
    & $keytool -list -v -keystore $backup -storepass:env MONEYNOTE_BACKUP_PASS -alias moneynote-release
    if ($LASTEXITCODE -ne 0) { throw '백업 파일을 열 수 없습니다.' }
} finally {
    Remove-Item Env:MONEYNOTE_SOURCE_PASS, Env:MONEYNOTE_BACKUP_PASS -ErrorAction SilentlyContinue
}
```

백업을 열어 표시된 SHA-256 인증서 지문이 `.release-signing\certificate.sha256`과 같은지 확인한다. 콜론과 영문 대소문자는 무시할 수 있다. 공개 지문도 함께 보관한다. 복구할 때는 `MONEYNOTE_KEYSTORE`, `MONEYNOTE_KEY_ALIAS`, `MONEYNOTE_STORE_PASSWORD`, `MONEYNOTE_KEY_PASSWORD`, `MONEYNOTE_SIGNING_SHA256`을 현재 PowerShell 프로세스에만 주입하고 출시 스크립트를 실행한다. 암호 입력은 `Read-Host -AsSecureString`을 사용하고 해당 콘솔은 작업 후 닫는다.

## 빌드와 게시

```powershell
# 로컬 후보 빌드, 서명·패키지명·버전·APK 리소스 검사
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\release.ps1 -Version 1.0.0
# 로컬에서 가상 데이터 단위 테스트도 필요한 경우에만
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\release.ps1 -Version 1.0.0 -VerifyTests
# 최초 정식 게시. 승인 입력 전까지 태그와 릴리스는 생성되지 않는다.
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\release.ps1 -Version 1.0.0 -Publish
```

1. 게시하려는 커밋을 검토해 main에 별도로 커밋·푸시한다. 로컬 작업 트리가 깨끗하고 HEAD가 원격 main과 일치해야 한다.
2. 같은 main 커밋의 최신 [Android CI](https://github.com/heforgor/MONEYNOTE/actions) 시도에서 두 필수 Job이 모두 완료되고 성공해야 한다. 한 Job만 재실행하면 최신 시도에 다른 Job이 빠질 수 있으므로 재실행할 때는 전체 Job을 실행한다. 스크립트는 시작할 때, 실기기 검증 후 태그를 만들 때, 초안을 공개하기 직전에 이 조건을 다시 확인한다.
3. 후보는 `build\releases\v1.0.0\MONEYNOTE-1.0.0.apk`와 `.apk.sha256`으로 출력된다. 게시 명령은 새 후보를 검증한 뒤 실제 기기 검증을 기다린다.
4. 실제 검증을 마친 뒤 정확한 `v1.0.0`을 터미널에 입력한다. 스크립트가 원격 태그를 만들고 APK와 해시를 초안에 업로드한 뒤 정식 릴리스로 전환한다. 다음 버전에는 `-Version`을 생략할 수 있다. 게시 절차는 [GitHub CLI 릴리스 문서](https://cli.github.com/manual/gh_release_create)를 참고한다.
5. [MONEYNOTE 저장소 URL](https://github.com/heforgor/MONEYNOTE)을 Obtainium에 추가한다. GitHub에서 해당 저장소와 Release APK를 읽을 수 있어야 하며, 공개 배포를 위해 저장소 설정을 자동 변경하지 않는다. [Obtainium](https://github.com/ImranR98/Obtainium)

## 실기기 테스트와 기존 디버그판

Debug 빌드는 에뮬레이터에서 실행한다. 실제 휴대폰 테스트에는 `-Publish` 없이 `release.ps1`로 생성한, 기존 출시 키로 서명된 `com.heforgor.moneynote` 후보 APK를 사용한다. 설치 전에 휴대폰에 설치된 앱과 후보 APK의 패키지명 및 서명 인증서 SHA-256을 확인한다. 서명이 다르면 설치를 중단하고, 원인 확인 중에는 기존 앱과 데이터를 그대로 둔다.

### 별도 승인을 받아 기존 디버그판을 전환할 때

디버그 APK와 정식 APK는 동일 패키지를 쓰지만 서명 키가 달라 덮어쓸 수 없다. 기존 앱에서 SQLite 백업을 내보내고 별도 위치에서 손상 여부와 복원 가능성을 확인한 후에만 디버그판 제거를 검토한다. 제거하면 앱 내부 데이터는 삭제된다. 백업에 포함되지 않는 설정은 별도로 기록한다. 정식판 설치 후 기존 백업을 복원해 거래·자산·잔액·첨부와 설정을 확인한다. 이후에는 동일 Release 키와 높은 versionCode로 덮어쓴다.

## 실패 대응

- 빌드나 서명·데이터 검증이 실패하면 게시하지 않는다. Gradle 오류, SDK 설정, 기대 지문과 후보 버전을 확인하고 다시 후보를 만든다.
- 태그 또는 게시 단계가 실패하면 `git ls-remote --tags origin`과 `gh release view v1.0.0 --repo heforgor/MONEYNOTE`로 원격 상태를 먼저 확인한다. 태그가 없으면 원인을 해결한 뒤 다시 실행한다.
- 이미 태그가 있다면 스크립트가 중복 실행을 막는다. 태그가 검증한 커밋을 가리키고 초안의 APK·해시가 일치하는 경우에만 검토를 거쳐 기존 초안을 재개한다. 일치하지 않거나 이미 게시됐다면 해당 태그를 덮어쓰지 않는다.
- `-AuditOnly`는 Git 이력, 인덱스, 작업 파일을 대상으로 민감 확장자 및 알려진 토큰 패턴을 검사한다. 패턴 검사로 모든 금융 문서나 임의 파일명 사용을 증명할 수 없으므로 업로드할 변경과 파일도 검토한다.
