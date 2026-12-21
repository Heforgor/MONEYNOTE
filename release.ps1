[CmdletBinding(DefaultParameterSetName='Build')]
param(
    [Parameter(ParameterSetName='Build')]
    [ValidatePattern('^[1-9][0-9]*\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$')][string]$Version,
    [Parameter(ParameterSetName='Build')][switch]$Publish,
    [Parameter(ParameterSetName='Build')][switch]$VerifyTests,
    [Parameter(ParameterSetName='Initialize',Mandatory)][switch]$InitializeSigning,
    [Parameter(ParameterSetName='Audit',Mandatory)][switch]$AuditOnly
)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$env:GH_PROMPT_DISABLED = '1'
$env:GIT_TERMINAL_PROMPT = '0'
$repo = 'heforgor/MONEYNOTE'
$package = 'com.heforgor.moneynote'
$signingDir = Join-Path $PSScriptRoot '.release-signing'
$stage = 'local checks'

function Invoke-Checked([string]$Tool, [string[]]$Arguments) {
    & $Tool @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$([IO.Path]::GetFileName($Tool)) failed (exit $LASTEXITCODE)." }
}

function Read-History {
    $tags = @(Invoke-Checked git @('ls-remote','--tags','--refs','origin') | ForEach-Object { ($_ -split '\s+')[1] })
    $rows = @(Invoke-Checked gh @('api','--paginate',"repos/$repo/releases?per_page=100",
        '--jq','.[] | [.tag_name, .draft, .prerelease] | @tsv'))
    $stable = @($rows | ForEach-Object {
        $f = $_ -split '\t'
        if ($f[1] -eq 'false' -and $f[2] -eq 'false' -and $f[0] -match '^v[1-9]\d*\.\d+\.\d+$') { $f[0] }
    } | Sort-Object -Descending { [version]$_.Substring(1) })
    [pscustomobject]@{ Tags = $tags; Releases = @($rows | ForEach-Object { ($_ -split '\t')[0] }); Stable = $stable }
}

function Assert-DataSafe {
    $names = '(?i)\.(sqlite3?|db|jks|keystore|p12|pfx|pem|key|apk|aab)(?:$|[-.])|(^|/)(\.release-signing|\.env(?:\.[^/]+)?|(?:key|keystore|local)\.properties|google-services\.json)(?:$|/)'
    $secrets = '(?i)(gh[pousr]_[a-z0-9]{30,}|github_pat_[a-z0-9_]{30,}|AKIA[A-Z0-9]{16}|-----BEGIN [A-Z ]*PRIVATE KEY-----|(?:storePassword|keyPassword|api[_-]?key|password|access[_-]?token|secret[_-]?key)\s*[:=]\s*["''][A-Za-z0-9+/=_-]{10,}["''])'
    $historical = @(Invoke-Checked git @('log','--all','--full-history','--format=','--name-only') | Where-Object { $_ -match $names })
    $files = @(Invoke-Checked git @('-c','core.quotePath=false','ls-files','--cached','--others','--exclude-standard') | Sort-Object -Unique)
    $paths = @($files | Where-Object { $_ -match $names })
    $patches = @(Invoke-Checked git @('log','--all','-p','--no-ext-diff','--no-textconv','-U0'))
    $patches += @(Invoke-Checked git @('diff','--cached','--no-ext-diff','--no-textconv','-U0'))
    $matchesInGit = @($patches | Where-Object { $_.StartsWith('+') -and $_ -match $secrets })
    $matchingFiles = @(foreach ($file in $files) {
        if ($file -match '(?i)\.(kt|kts|java|xml|json|yml|yaml|toml|properties|ps1|md|txt|gradle)$' -and
            (Test-Path -LiteralPath $file -PathType Leaf) -and (Select-String -LiteralPath $file -Pattern $secrets -Quiet)) { 1 }
    })
    if ($historical.Count + $paths.Count + $matchesInGit.Count + $matchingFiles.Count -gt 0) {
        throw 'Potential private data or credentials in Git or source. Review locally without printing secret values.'
    }
    Write-Host 'Sensitive paths and known secret patterns: no matches in reachable local history, index and source.'
}

function Get-ApkInfo([string]$Apk) {
    $badging = @(Invoke-Checked $aapt @('dump','badging',$Apk))
    $metadata = $badging | Select-Object -First 1
    if ($metadata -notmatch "^package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']+)'") {
        throw 'Cannot parse APK package metadata.'
    }
    $info = [pscustomobject]@{ Package = $Matches[1]; Code = [int]$Matches[2]; Version = $Matches[3]; Pin = '' }
    $signatures = @(Invoke-Checked $apkSigner @('verify','--Werr','--print-certs',$Apk) |
        Select-String '^Signer #\d+ certificate SHA-256 digest:\s*([a-fA-F0-9]{64})\s*$')
    if ($signatures.Count -ne 1) { throw 'Expected exactly one valid APK signing certificate.' }
    $info.Pin = $signatures[0].Matches[0].Groups[1].Value.ToLowerInvariant()
    return $info
}

function Assert-ApkAssets([string]$Apk) {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead($Apk)
    try {
        $allowed = @('assets/licenses/pretendard/LICENSE.txt','assets/dexopt/baseline.prof','assets/dexopt/baseline.profm')
        $allowed += @('assets/pc/index.html','assets/pc/style.css','assets/pc/app.js')
        $extra = @($zip.Entries | Where-Object {
            $_.FullName -match '(?i)\.(sqlite3?|db|jks|keystore|p12|pfx|pem|key)(?:$|[-.])' -or
            ($_.FullName -match '^(assets/|res/raw[^/]*/)' -and $_.Name -and $_.FullName -notin $allowed)
        })
        if ($extra.Count) { throw 'APK contains an unexpected asset, raw resource, or sensitive file type.' }
    } finally { $zip.Dispose() }
}

Push-Location $PSScriptRoot
$previousApk = $null
try {
    $top = Invoke-Checked git @('rev-parse','--show-toplevel')
    if ([IO.Path]::GetFullPath($top) -ne [IO.Path]::GetFullPath($PSScriptRoot)) { throw 'Not the MONEYNOTE Git root.' }
    $origin = Invoke-Checked git @('config','--get','remote.origin.url')
    if ($origin -notmatch '^(?:https://github\.com/|git@github\.com:|ssh://git@github\.com/)heforgor/MONEYNOTE(?:\.git)?/?$') {
        throw 'Unexpected MONEYNOTE origin.'
    }
    Assert-DataSafe
    if ($AuditOnly) { return }
    if (!$env:JAVA_HOME -or !(Test-Path (Join-Path $env:JAVA_HOME 'bin\keytool.exe'))) {
        $env:JAVA_HOME = Join-Path $env:ProgramFiles 'Android\Android Studio\jbr'
    }
    $keytool = Join-Path $env:JAVA_HOME 'bin\keytool.exe'
    if (!(Test-Path $keytool -PathType Leaf)) { throw 'Set JAVA_HOME to the Android Studio JBR or compatible JDK.' }
    $env:Path = "$(Join-Path $env:JAVA_HOME 'bin');$env:Path"
    $stage = 'checking remote release history'
    $history = Read-History
    $keyFile = Join-Path $signingDir 'moneynote-release.p12'
    $passwordFile = Join-Path $signingDir 'password.dpapi'
    $pinFile = Join-Path $signingDir 'certificate.sha256'

    if ($InitializeSigning) {
        $stage = 'creating MONEYNOTE signing identity'
        if ($history.Tags.Count -or $history.Releases.Count -or @(Invoke-Checked git @('tag','--list','v*')).Count) {
            throw 'Release history exists. Restore the original signing key.'
        }
        if ($env:MONEYNOTE_KEYSTORE -or (Test-Path $signingDir)) { throw 'Signing configuration already exists.' }
        Invoke-Checked git @('check-ignore','-q','--','.release-signing/moneynote-release.p12')
        New-Item -ItemType Directory -Path $signingDir | Out-Null
        $bytes = New-Object byte[] 32
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
        $env:MONEYNOTE_STORE_PASSWORD = [Convert]::ToBase64String($bytes)
        try {
            ConvertTo-SecureString $env:MONEYNOTE_STORE_PASSWORD -AsPlainText -Force |
                ConvertFrom-SecureString | Set-Content -LiteralPath $passwordFile -Encoding ASCII
            Invoke-Checked $keytool @('-genkeypair','-noprompt','-storetype','PKCS12','-keystore',$keyFile,
                '-alias','moneynote-release','-keyalg','RSA','-keysize','3072','-validity','12000',
                '-dname','CN=MONEYNOTE Release','-storepass:env','MONEYNOTE_STORE_PASSWORD')
            $pem = (Invoke-Checked $keytool @('-exportcert','-rfc','-keystore',$keyFile,
                '-alias','moneynote-release','-storepass:env','MONEYNOTE_STORE_PASSWORD')) -join ''
            $algorithm = [Security.Cryptography.SHA256]::Create()
            try {
                $cert = [Convert]::FromBase64String(($pem -replace '-----BEGIN CERTIFICATE-----|-----END CERTIFICATE-----|\s',''))
                [BitConverter]::ToString($algorithm.ComputeHash($cert)).Replace('-','').ToLowerInvariant() |
                    Set-Content -LiteralPath $pinFile -Encoding ASCII
            } finally { $algorithm.Dispose() }
        } finally { Remove-Item Env:MONEYNOTE_STORE_PASSWORD -ErrorAction SilentlyContinue }
        Write-Host 'Signing initialized. Back up the release key and its password before publishing.'
        return
    }

    $latest = $history.Stable | Select-Object -First 1
    if (!$Version) {
        if ($latest) {
            $prior = [version]$latest.Substring(1)
            $Version = "$($prior.Major).$($prior.Minor).$($prior.Build + 1)"
        } else { $Version = '1.0.0' }
    }
    $requested = [version]$Version
    if ($requested.Major -gt 2100 -or $requested.Minor -gt 999 -or $requested.Build -gt 999) {
        throw 'Version cannot be encoded. Choose the next minor at patch 999.'
    }
    $code = 2 + ($requested.Major - 1) * 1000000 + $requested.Minor * 1000 + $requested.Build
    $tag = "v$Version"

    function Assert-NewRelease($State) {
        if ($State.Tags -contains "refs/tags/$tag" -or $State.Releases -contains $tag -or
            @(Invoke-Checked git @('tag','--list',$tag)).Count) { throw "$tag already exists. See the recovery guide." }
        if (@($State.Stable | Where-Object { [version]$_.Substring(1) -ge $requested }).Count) { throw 'Version must exceed the latest stable release.' }
        if (!$State.Stable.Count -and ($State.Tags.Count -or $State.Releases.Count)) {
            throw 'Unverified pre-release or tag history. Check signing and versionCode before publishing.'
        }
    }
    Assert-NewRelease $history
    $head = Invoke-Checked git @('rev-parse','HEAD')
    function Assert-PublishReady {
        if (@(Invoke-Checked git @('status','--porcelain','--untracked-files=all')).Count) { throw 'Publishing requires a clean working tree.' }
        if ((Invoke-Checked git @('branch','--show-current')) -ne 'main' -or
            (Invoke-Checked git @('rev-parse','HEAD')) -ne $head) { throw 'Publishing requires the original main commit.' }
        $remote = Invoke-Checked git @('ls-remote','--exit-code','origin','refs/heads/main')
        if (($remote -split '\s+')[0] -ne $head) { throw 'HEAD must equal remote main.' }
        $runsUrl = "repos/$repo/actions/workflows/android-ci.yml/runs?branch=main&event=push&head_sha=$head&per_page=1"
        $runs = (Invoke-Checked gh @('api', $runsUrl) | Out-String | ConvertFrom-Json).workflow_runs
        $run = $runs | Select-Object -First 1
        if (!$run -or $run.head_sha -ne $head -or $run.head_branch -ne 'main' -or $run.event -ne 'push' -or
            $run.status -ne 'completed' -or $run.conclusion -ne 'success' -or !$run.id -or !$run.run_attempt) {
            throw 'The latest Android CI run must succeed for this main commit.'
        }
        $jobsUrl = "repos/$repo/actions/runs/$($run.id)/attempts/$($run.run_attempt)/jobs?per_page=100"
        $jobs = (Invoke-Checked gh @('api', $jobsUrl) | Out-String | ConvertFrom-Json).jobs
        $required = @{
            'build-and-test' = 'Run unit tests and Android Lint'
            'release-smoke-test' = 'Verify Release launch and navigation'
        }
        foreach ($name in $required.Keys) {
            $job = @($jobs | Where-Object { $_.name -ceq $name })
            if ($job.Count -ne 1 -or $job[0].status -ne 'completed' -or $job[0].conclusion -ne 'success') {
                throw "Android CI job '$name' must run and succeed in the latest attempt. $($run.html_url)"
            }
            $step = @($job[0].steps | Where-Object { $_.name -ceq $required[$name] })
            if ($step.Count -ne 1 -or $step[0].status -ne 'completed' -or $step[0].conclusion -ne 'success') {
                throw "Android CI verification step for '$name' did not succeed. $($run.html_url)"
            }
        }
    }
    if ($Publish) { Assert-PublishReady }

    $sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT }
        else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
    $buildTools = Join-Path $sdk 'build-tools\36.0.0'
    $aapt = Join-Path $buildTools 'aapt.exe'
    $apkSigner = Join-Path $buildTools 'apksigner.bat'
    if (!(Test-Path $aapt) -or !(Test-Path $apkSigner)) { throw 'Install Android SDK Build-Tools 36.0.0.' }
    $stage = 'loading release signing'
    if (!$env:MONEYNOTE_KEYSTORE) {
        if (!(Test-Path $keyFile) -or !(Test-Path $passwordFile) -or !(Test-Path $pinFile)) {
            throw 'Initialize signing or recover the existing signing configuration.'
        }
        $env:MONEYNOTE_KEYSTORE = $keyFile
        $env:MONEYNOTE_KEY_ALIAS = 'moneynote-release'
        $secure = ConvertTo-SecureString (Get-Content -Raw -LiteralPath $passwordFile).Trim()
        $env:MONEYNOTE_STORE_PASSWORD = [System.Net.NetworkCredential]::new('', $secure).Password
        $env:MONEYNOTE_KEY_PASSWORD = $env:MONEYNOTE_STORE_PASSWORD
        $env:MONEYNOTE_SIGNING_SHA256 = (Get-Content -Raw -LiteralPath $pinFile).Trim()
    }
    $pin = $env:MONEYNOTE_SIGNING_SHA256 -replace ':',''
    if ($pin -notmatch '^[0-9a-fA-F]{64}$' -or !$env:MONEYNOTE_KEY_ALIAS -or !$env:MONEYNOTE_STORE_PASSWORD -or
        !$env:MONEYNOTE_KEY_PASSWORD) { throw 'Signing credentials or SHA-256 certificate pin are missing.' }
    $pin = $pin.ToLowerInvariant()
    if ($latest) {
        $stage = 'verifying compatibility with the published APK'
        New-Item -ItemType Directory -Path 'build' -Force | Out-Null
        $previousApk = Join-Path $PSScriptRoot ("build\previous-" + [guid]::NewGuid().ToString('N') + '.apk')
        Invoke-Checked gh @('release','download',$latest,'--repo',$repo,
            '--pattern',"MONEYNOTE-$($latest.Substring(1)).apk",'--output',$previousApk)
        $old = Get-ApkInfo $previousApk
        if ($old.Package -ne $package -or $old.Pin -ne $pin -or $old.Code -ge $code) {
            throw 'Previous APK has an incompatible package, certificate, or versionCode.'
        }
    }
    $stage = 'building and verifying release APK'
    $tasks = @(':app:assembleRelease')
    if ($VerifyTests) { $tasks += ':app:testDebugUnitTest' }
    $env:MONEYNOTE_LEGACY_TEST_FILE = ''
    Invoke-Checked (Join-Path $PSScriptRoot 'gradlew.bat') ($tasks + @('--no-daemon','--no-configuration-cache','--console=plain',
        "-PmoneyNoteVersionName=$Version","-PmoneyNoteVersionCode=$code"))
    $apk = Join-Path $PSScriptRoot 'app\build\outputs\apk\release\app-release.apk'
    $info = Get-ApkInfo $apk
    if ($info.Package -ne $package -or $info.Code -ne $code -or $info.Version -ne $Version -or $info.Pin -ne $pin) {
        throw 'APK package, version, versionCode or signing certificate does not match.'
    }
    Assert-ApkAssets $apk
    $dir = Join-Path $PSScriptRoot "build\releases\$tag"
    New-Item -ItemType Directory -Path $dir -Force | Out-Null
    $candidate = Join-Path $dir "MONEYNOTE-$Version.apk"
    Copy-Item -LiteralPath $apk -Destination $candidate -Force
    $sha = (Get-FileHash -LiteralPath $candidate -Algorithm SHA256).Hash.ToLowerInvariant()
    $checksum = "$candidate.sha256"
    "$sha  $(Split-Path $candidate -Leaf)" | Set-Content -LiteralPath $checksum -Encoding ASCII
    Write-Host "Verified: $package $Version (code $code), signer SHA-256 $pin"
    Write-Host "Candidate: $candidate"
    if (!$Publish) { return }

    $stage = 'waiting for device verification'
    if ((Read-Host "Back up data and test the candidate on a device, then type $tag to publish") -cne $tag) {
        Write-Host 'Approval not given. No tag or release created.'
        return
    }
    Assert-PublishReady
    Assert-NewRelease (Read-History)
    if ((Get-FileHash -LiteralPath $candidate -Algorithm SHA256).Hash.ToLowerInvariant() -ne $sha) { throw 'Candidate APK changed.' }
    $stage = "creating $tag and uploading draft assets"
    Invoke-Checked git @('push','origin',"$($head):refs/tags/$tag")
    $remoteTag = Invoke-Checked git @('ls-remote','--exit-code','origin',"refs/tags/$tag")
    if (($remoteTag -split '\s+')[0] -ne $head) { throw 'Remote tag does not point at the verified commit.' }
    Invoke-Checked gh @('release','create',$tag,$candidate,$checksum,'--repo',$repo,'--verify-tag','--draft',
        '--title',"MONEYNOTE $tag",'--generate-notes','--fail-on-no-commits')
    $stage = "rechecking release conditions before publishing draft $tag"
    Assert-PublishReady
    $stage = "publishing draft $tag"
    Invoke-Checked gh @('release','edit',$tag,'--repo',$repo,'--draft=false','--latest')
} catch {
    Write-Warning "Stopped during $stage. See RELEASE_GUIDE.md. If publication began, inspect the remote tag and draft before retrying."
    throw
} finally {
    if ($previousApk -and (Test-Path $previousApk)) { Remove-Item -LiteralPath $previousApk }
    Pop-Location
}
