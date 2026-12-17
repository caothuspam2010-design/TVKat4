@echo off & goto :init
<#
:init
chcp 65001 >nul
set "SELF_BAT=%~f0"
powershell -NoProfile -ExecutionPolicy Bypass -Command "$code = [System.IO.File]::ReadAllText($env:SELF_BAT, [System.Text.Encoding]::UTF8); $script = $code.Substring($code.IndexOf('#' + '>') + 2); Invoke-Expression $script"
pause
exit /b
#>

$ErrorActionPreference = "Continue"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$rootDir = (Get-Location).Path
$timestamp = Get-Date -Format "yyyyMMdd_HHmmss"
$backupRoot = Join-Path $rootDir "error_backups"
$sessionBackupDir = Join-Path $backupRoot $timestamp

if (-not (Test-Path $sessionBackupDir)) {
    New-Item -ItemType Directory -Path $sessionBackupDir -Force | Out-Null
}

# Cac file xuat ra tai thu muc goc (de ban mo/gui ngay)
$reportRoot = Join-Path $rootDir "Checkloi_tonghop_report.txt"
$part2Root  = Join-Path $rootDir "Checkloi_part2.txt"
$sourceRoot = Join-Path $rootDir "Checkloi_source.txt"

# Cac ban sao luu theo phien (khong bi ghi de)
$reportBackup = Join-Path $sessionBackupDir "Checkloi_tonghop_report_$timestamp.txt"
$part2Backup  = Join-Path $sessionBackupDir "Checkloi_part2_$timestamp.txt"
$sourceBackup = Join-Path $sessionBackupDir "Checkloi_source_$timestamp.txt"

$excludeRegex = '\\(\.git|\.gradle|\.idea|build|generated|node_modules|error_backups|source_audit_backups)(\\|$)'
$sourceExts = @('.java', '.kt', '.xml', '.gradle', '.kts', '.properties', '.json', '.js', '.ts', '.html', '.css', '.pro')
$part2Names = @('AndroidManifest.xml', 'SearchActivity.java', 'AppErrorLogger.java', 'DeviceUtils.java', 'activity_player.xml', 'activity_main.xml')

Write-Host "====================================================================" -ForegroundColor Cyan
Write-Host "  HE THONG KIEM TRA TOAN DIEN DU AN ANDROID (ALL-IN-ONE)" -ForegroundColor Cyan
Write-Host "  Thu muc du an : $rootDir"
Write-Host "  Phien sao luu : error_backups\$timestamp"
Write-Host "====================================================================" -ForegroundColor Cyan
Write-Host ""

# ====================================================================
# BUOC 1: QUET CAU TRUC THU MUC & KIEM TRA LOI MA NGUON TINH
# ====================================================================
Write-Host "[1/6] Dang quet cay thu muc, cu phap XML, package va cau truc code..." -ForegroundColor Yellow

$allEntries = Get-ChildItem -Path $rootDir -Recurse -ErrorAction SilentlyContinue | Where-Object {
    ($_.FullName -notmatch $excludeRegex) -and ($_.Name -notmatch '^Checkloi_.*\.txt$')
} | Sort-Object FullName

$allFiles = $allEntries | Where-Object { -not $_.PSIsContainer }
$sourceFiles = $allFiles | Where-Object { $sourceExts -contains $_.Extension.ToLower() }

$staticIssues = New-Object System.Collections.Generic.List[string]
$staticWarnings = New-Object System.Collections.Generic.List[string]
$classMap = @{}

foreach ($xf in ($sourceFiles | Where-Object { $_.Extension.ToLower() -eq '.xml' })) {
    $relPath = $xf.FullName.Substring($rootDir.Length).TrimStart('\')
    if ($xf.Length -eq 0) {
        $staticIssues.Add("[XML RONG] $relPath (File 0 byte)")
        continue
    }
    try {
        $xmlDoc = New-Object System.Xml.XmlDocument
        $xmlDoc.Load($xf.FullName)
    } catch {
        $msg = $_.Exception.Message -replace "`r|`n", " "
        $staticIssues.Add("[LOI CU PHAP XML] $relPath -> $msg")
    }
    if ($relPath -match '(^|\\)res\\' -and $xf.Name -cmatch '[A-Z\s\-]') {
        $staticIssues.Add("[TEN FILE RES SAI QUY TAC] $relPath (Chi dung chu thuong a-z, so 0-9 va dau _)")
    }
}

foreach ($rf in ($allFiles | Where-Object { ($_.FullName.Substring($rootDir.Length).TrimStart('\') -match '(^|\\)res\\') -and ($_.Extension.ToLower() -ne '.xml') })) {
    $relPath = $rf.FullName.Substring($rootDir.Length).TrimStart('\')
    if ($rf.Name -cmatch '[A-Z\s\-]') {
        $staticIssues.Add("[TEN TAI NGUYEN RES SAI QUY TAC] $relPath (Chua chu in hoa, khoang trang hoac dau -)")
    }
}

foreach ($sf in $sourceFiles) {
    $relPath = $sf.FullName.Substring($rootDir.Length).TrimStart('\')
    $ext = $sf.Extension.ToLower()

    if ($sf.Length -eq 0) {
        $staticIssues.Add("[FILE MA NGUON RONG] $relPath (0 byte)")
        continue
    }

    $rawContent = Get-Content -LiteralPath $sf.FullName -Raw -Encoding UTF8 -ErrorAction SilentlyContinue
    if ($null -eq $rawContent) { continue }

    if ($rawContent.Contains([char]0xFFFD)) {
        $staticWarnings.Add("[LOI MA HOA UTF-8] $relPath (Phat hien ky tu loi font/encoding)")
    }

    if ($ext -eq '.java' -or $ext -eq '.kt') {
        if ($rawContent -match '(?m)^\s*package\s+([a-zA-Z0-9_.]+)') {
            $declaredPkg = $matches[1]
            $expectedSubPath = $declaredPkg -replace '\.', '\'
            $parentDir = Split-Path $sf.FullName -Parent
            if (-not $parentDir.EndsWith($expectedSubPath, [System.StringComparison]::OrdinalIgnoreCase)) {
                $staticIssues.Add("[LECH THU MUC PACKAGE] $relPath -> Khai bao 'package $declaredPkg' nhung nam sai thu muc!")
            }
        } elseif ($relPath -match '\\src\\main\\(java|kotlin)\\') {
            $staticWarnings.Add("[THIEU PACKAGE] $relPath -> Khong tim thay dong khai bao 'package ...'")
        }

        $baseName = $sf.BaseName
        if (-not $classMap.ContainsKey($baseName)) {
            $classMap[$baseName] = New-Object System.Collections.Generic.List[string]
        }
        $classMap[$baseName].Add($relPath)

        if ($rawContent -match 'catch\s*\([^)]+\)\s*\{\s*\}') {
            $staticWarnings.Add("[KHOI CATCH RONG] $relPath -> Co khoi catch (...) {} bo qua ngoai le")
        }
    }

    if ($ext -in @('.java', '.kt', '.gradle', '.kts', '.json', '.js', '.ts', '.css')) {
        $cleanedCode = $rawContent -replace '(?s)/\*.*?\*/', '' -replace '(?m)//.*$', '' -replace '"(?:\\.|[^"\\])*"', '""'
        $openBraces = ([regex]::Matches($cleanedCode, '\{')).Count
        $closeBraces = ([regex]::Matches($cleanedCode, '\}')).Count
        if ($openBraces -ne $closeBraces) {
            $staticIssues.Add("[LECH NGOAC NHON { }] $relPath -> Ngoac mo ($openBraces) khac ngoac dong ($closeBraces)")
        }
    }

    if ($ext -in @('.java', '.kt', '.xml') -and $rawContent -match 'http://(?!schemas\.android\.com|www\.w3\.org|ns\.adobe\.com|localhost|127\.0\.0\.1)') {
        $staticWarnings.Add("[CLEARTEXT HTTP] $relPath -> Chua URL 'http://' (co the bi chan tren Android 9+)")
    }
}

foreach ($kv in $classMap.GetEnumerator()) {
    if ($kv.Value.Count -gt 1) {
        $staticWarnings.Add("[TRUNG TEN CLASS] $($kv.Key) xuat hien o nhieu noi: $($kv.Value -join ' | ')")
    }
}

# ====================================================================
# BUOC 2, 3, 4: GRADLE CLEAN -> ASSEMBLEDEBUG -> LINT
# ====================================================================
$hasGradle = Test-Path (Join-Path $rootDir "gradlew.bat")
$cleanExit = -1
$buildExit = -1
$lintExit  = -1
$cleanLog  = ""
$buildLog  = ""
$lintLog   = ""

if ($hasGradle) {
    Write-Host "[2/6] Dang don sach bo nho dem cu (gradlew.bat clean)..." -ForegroundColor Yellow
    $cleanOut = cmd.exe /c "gradlew.bat clean 2>&1"
    $cleanExit = $LASTEXITCODE
    $cleanLog = ($cleanOut | Out-String)

    Write-Host "[3/6] Dang quet loi bien dich toan du an (assembleDebug --stacktrace)..." -ForegroundColor Yellow
    $buildOut = cmd.exe /c "gradlew.bat assembleDebug --stacktrace 2>&1"
    $buildExit = $LASTEXITCODE
    $buildLog = ($buildOut | Out-String)

    Write-Host "[4/6] Dang quet loi tai nguyen va tuong thich API (gradlew.bat lint)..." -ForegroundColor Yellow
    $lintOut = cmd.exe /c "gradlew.bat lint 2>&1"
    $lintExit = $LASTEXITCODE
    $lintLog = ($lintOut | Out-String)
} else {
    Write-Host "[2-4/6] Bo qua Gradle (Khong tim thay gradlew.bat tai thu muc nay)..." -ForegroundColor DarkGray
}

# ====================================================================
# BUOC 5: LAY LOG LOI THUC TE TU THIET BI / TV QUA ADB LOGCAT
# ====================================================================
Write-Host "[5/6] Dang kiem tra log loi thuc te tren thiet bi / TV (ADB Logcat)..." -ForegroundColor Yellow
$adbSection = ""
$adbCmd = Get-Command adb -ErrorAction SilentlyContinue
if ($null -ne $adbCmd) {
    $devicesOut = cmd.exe /c "adb devices 2>&1" | Out-String
    if ($devicesOut -match '(?m)^\S+\s+device\r?$') {
        $logcatOut = cmd.exe /c "adb logcat -d *:E 2>&1" | Out-String
        $adbSection = $logcatOut
    } else {
        $adbSection = "Khong co thiet bi Android hoac TV nao dang ket noi ADB."
    }
} else {
    $adbSection = "May tinh chua cai dat ADB hoac chua them ADB vao bien moi truong PATH."
}

# ====================================================================
# BUOC 6: TONG HOP BAO CAO & XUAT MA NGUON (PART2 + FULL SOURCE)
# ====================================================================
Write-Host "[6/6] Dang xuat bao cao tong hop va sao luu toan bo ma nguon..." -ForegroundColor Yellow

$report = New-Object System.Text.StringBuilder
[void]$report.AppendLine("====================================================================")
[void]$report.AppendLine("BAO CAO KIEM TRA TOAN DIEN DU AN ANDROID (ALL-IN-ONE)")
[void]$report.AppendLine("Thoi gian quet    : $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')")
[void]$report.AppendLine("Thu muc du an     : $rootDir")
[void]$report.AppendLine("Tong so file quet : $($allFiles.Count) file ($($sourceFiles.Count) file ma nguon/cau hinh)")
[void]$report.AppendLine("Thu muc sao luu   : $sessionBackupDir")
[void]$report.AppendLine("====================================================================")
[void]$report.AppendLine("")

# PHAN 1: TOM TAT TRANG THAI TONG QUAT
[void]$report.AppendLine("[PHAN 1: TOM TAT KET QUA KIEM TRA]")
[void]$report.AppendLine("--------------------------------------------------------------------")
[void]$report.AppendLine("1. Loi cau truc & cu phap tinh : $($staticIssues.Count) loi nghiem trong | $($staticWarnings.Count) canh bao")
if ($hasGradle) {
    $cleanStatus = if ($cleanExit -eq 0) { "THANH CONG (Da xoa cache cu)" } else { "CANH BAO (Ma loi $cleanExit - Co the file bi khoa boi Android Studio)" }
    $buildStatus = if ($buildExit -eq 0) { "THANH CONG (Khong co loi bien dich)" } else { "THAT BAI (Ma loi $buildExit)" }
    $lintStatus  = if ($lintExit -eq 0)  { "THANH CONG (Khong co loi Lint)" } else { "CO CANH BAO / LOI (Ma loi $lintExit)" }
    [void]$report.AppendLine("2. Trang thai Gradle Clean     : $cleanStatus")
    [void]$report.AppendLine("3. Trang thai Gradle Build     : $buildStatus")
    [void]$report.AppendLine("4. Trang thai Gradle Lint      : $lintStatus")
} else {
    [void]$report.AppendLine("2. Trang thai Gradle           : Khong ap dung (Khong co gradlew.bat)")
}
[void]$report.AppendLine("")

# PHAN 2: CHI TIET LOI CAU TRUC & MA NGUON TINH
[void]$report.AppendLine("[PHAN 2: LOI CAU TRUC, XML, PACKAGE & CANH BAO CODE]")
[void]$report.AppendLine("--------------------------------------------------------------------")
if ($staticIssues.Count -eq 0 -and $staticWarnings.Count -eq 0) {
    [void]$report.AppendLine("-> Sach loi cau truc tinh (XML, package, ngoac nhon deu hop le).")
} else {
    foreach ($i in $staticIssues)   { [void]$report.AppendLine(" [LOI]      $i") }
    foreach ($w in $staticWarnings) { [void]$report.AppendLine(" [CANH BAO] $w") }
}
[void]$report.AppendLine("")

# PHAN 3: TRICH LOC LOI BIEN DICH GRADLE & LINT
if ($hasGradle) {
    [void]$report.AppendLine("[PHAN 3: TRICH LOC LOI BIEN DICH GRADLE & LINT]")
    [void]$report.AppendLine("--------------------------------------------------------------------")
    if ($buildExit -ne 0) {
        $buildLines = $buildLog -split "`r?`n"
        $lineNo = 0
        foreach ($bl in $buildLines) {
            $lineNo++
            if ($bl -match 'FAILURE:|What went wrong:|Caused by:|error:|Execution failed') {
                [void]$report.AppendLine(" [Build Dong $lineNo] $bl")
            }
        }
    } else {
        [void]$report.AppendLine("-> Build assembleDebug thanh cong, khong co loi bien dich.")
    }
    if ($lintExit -ne 0) {
        [void]$report.AppendLine("--- Trich loc Gradle Lint ---")
        $lintLines = $lintLog -split "`r?`n"
        $lNo = 0
        foreach ($ll in $lintLines) {
            $lNo++
            if ($ll -match 'Error:|Explanation:|lint-results') {
                [void]$report.AppendLine(" [Lint Dong $lNo] $ll")
            }
        }
    }
    [void]$report.AppendLine("")
}

# PHAN 4: LOG LOI THUC TE TU ADB LOGCAT
[void]$report.AppendLine("[PHAN 4: LOG LOI THUC TE TREN THIET BI / TV (ADB LOGCAT *:E)]")
[void]$report.AppendLine("--------------------------------------------------------------------")
[void]$report.AppendLine($adbSection.TrimEnd())
[void]$report.AppendLine("")

# PHAN 5: SO DO CAY THU MUC TOAN DU AN
[void]$report.AppendLine("[PHAN 5: SO DO CAY THU MUC TOAN DU AN]")
[void]$report.AppendLine("--------------------------------------------------------------------")
[void]$report.AppendLine((Split-Path $rootDir -Leaf) + "\")
foreach ($entry in $allEntries) {
    $rel = $entry.FullName.Substring($rootDir.Length).TrimStart('\')
    $depth = ($rel.Split('\').Count - 1)
    $indent = ("|   " * $depth) + "+-- "
    if ($entry.PSIsContainer) {
        [void]$report.AppendLine("$indent[$($entry.Name)]")
    } else {
        $sizeKb = [math]::Round($entry.Length / 1KB, 1)
        [void]$report.AppendLine("$indent$($entry.Name) ($sizeKb KB)")
    }
}
[void]$report.AppendLine("")

# PHAN 6: TOAN BO LOG CHI TIET GRADLE
if ($hasGradle) {
    if ($cleanExit -ne 0) {
        [void]$report.AppendLine("[PHAN 6A: CHI TIET LOG GRADLE CLEAN]")
        [void]$report.AppendLine("--------------------------------------------------------------------")
        [void]$report.AppendLine($cleanLog.TrimEnd())
        [void]$report.AppendLine("")
    }
    [void]$report.AppendLine("[PHAN 6B: TOAN BO LOG GRADLE ASSEMBLEDEBUG]")
    [void]$report.AppendLine("--------------------------------------------------------------------")
    [void]$report.AppendLine($buildLog.TrimEnd())
    [void]$report.AppendLine("")

    [void]$report.AppendLine("[PHAN 6C: TOAN BO LOG GRADLE LINT]")
    [void]$report.AppendLine("--------------------------------------------------------------------")
    [void]$report.AppendLine($lintLog.TrimEnd())
    [void]$report.AppendLine("")
}

$finalReportText = $report.ToString()
[System.IO.File]::WriteAllText($reportRoot, $finalReportText, [System.Text.Encoding]::UTF8)
[System.IO.File]::WriteAllText($reportBackup, $finalReportText, [System.Text.Encoding]::UTF8)

# Xuat Checkloi_part2.txt (Cac file cau hinh va man hinh/tien ich chinh)
$part2Files = $sourceFiles | Where-Object {
    ($_.Extension.ToLower() -eq '.gradle') -or ($part2Names -contains $_.Name)
}
$part2Builder = New-Object System.Text.StringBuilder
foreach ($pf in $part2Files) {
    [void]$part2Builder.AppendLine("")
    [void]$part2Builder.AppendLine("===== $($pf.FullName) =====")
    [void]$part2Builder.AppendLine("")
    $c = Get-Content -LiteralPath $pf.FullName -Raw -Encoding UTF8 -ErrorAction SilentlyContinue
    if ($null -ne $c) { [void]$part2Builder.AppendLine($c) }
}
$part2Text = $part2Builder.ToString()
[System.IO.File]::WriteAllText($part2Root, $part2Text, [System.Text.Encoding]::UTF8)
[System.IO.File]::WriteAllText($part2Backup, $part2Text, [System.Text.Encoding]::UTF8)

# Xuat Checkloi_source.txt (Muc luc + Toan bo ma nguon du an)
$srcBuilder = New-Object System.Text.StringBuilder
[void]$srcBuilder.AppendLine("====================================================================")
[void]$srcBuilder.AppendLine("MUC LUC TOAN BO MA NGUON DU AN ($($sourceFiles.Count) FILE)")
[void]$srcBuilder.AppendLine("Thoi gian xuat: $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')")
[void]$srcBuilder.AppendLine("====================================================================")
$idx = 1
foreach ($sf in $sourceFiles) {
    $rel = $sf.FullName.Substring($rootDir.Length).TrimStart('\')
    [void]$srcBuilder.AppendLine("$idx. $rel")
    $idx++
}
[void]$srcBuilder.AppendLine("====================================================================")
[void]$srcBuilder.AppendLine("")

foreach ($sf in $sourceFiles) {
    [void]$srcBuilder.AppendLine("")
    [void]$srcBuilder.AppendLine("===== $($sf.FullName) =====")
    [void]$srcBuilder.AppendLine("")
    $c = Get-Content -LiteralPath $sf.FullName -Raw -Encoding UTF8 -ErrorAction SilentlyContinue
    if ($null -ne $c) { [void]$srcBuilder.AppendLine($c) }
}
$srcText = $srcBuilder.ToString()
[System.IO.File]::WriteAllText($sourceRoot, $srcText, [System.Text.Encoding]::UTF8)
[System.IO.File]::WriteAllText($sourceBackup, $srcText, [System.Text.Encoding]::UTF8)

Write-Host ""
Write-Host "====================================================================" -ForegroundColor Green
Write-Host "  HOAN TAT KIEM TRA TOAN DIEN & SAO LUU DU AN!" -ForegroundColor Green
Write-Host "  - Loi cau truc tinh : $($staticIssues.Count) loi | $($staticWarnings.Count) canh bao" -ForegroundColor Yellow
if ($hasGradle) {
    Write-Host "  - Trang thai Build    : $(if ($buildExit -eq 0) { 'THANH CONG' } else { 'CO LOI (Xem chi tiet trong bao cao)' })" -ForegroundColor Yellow
}
Write-Host "  1. Bao cao tong hop   : Checkloi_tonghop_report.txt"
Write-Host "  2. File cau hinh/chinh: Checkloi_part2.txt ($($part2Files.Count) file)"
Write-Host "  3. Toan bo ma nguon   : Checkloi_source.txt ($($sourceFiles.Count) file)"
Write-Host "  4. Ban sao luu lich su: error_backups\$timestamp\"
Write-Host "====================================================================" -ForegroundColor Green

Start-Process notepad.exe $reportRoot