<#
.SYNOPSIS
    万象智合 OmniSynth · 小版本发布脚本（版本号 + 提交 + tag + 推送 一条龙）。

.DESCRIPTION
    每完成一个小任务，用本脚本收口发布，保证以下几件事永远同步：
      1. omnisynth-server/pom.xml 的 <version> 与 omnisynth-portal/package.json 的 "version" 一致；
      2. 提交信息里带上 (vX.Y.Z) 版本标记；
      3. 打好附注 tag vX.Y.Z（远端点开能看到该版本做了什么）；
      4. 推送到指定分支并单独推 tag，推送后回读各远程确认 tag 已落地
         （origin 可配置多个推送地址，GitHub 与 Gitee 会同时收到分支与 tag）。

    设计原则：
      - 版本号只允许「递增修订号」，脚本会校验新版本必须大于当前版本，
        防止手滑把版本改小导致镜像 tag 混乱；
      - 默认在推送前做一次「只读预检」，发现版本号文件不一致、工作区有未预期改动时直接中止；
      - 任何一步失败立即停止并回滚到执行前的版本号（本地文件层面），不会留下半成品。

.PARAMETER Version
    目标版本号，形如 2.2.18（不带 v 前缀）。不传时自动把修订号 +1。

.PARAMETER Message
    提交信息正文。脚本会自动在末尾追加 (vX.Y.Z)。

.PARAMETER Branch
    推送目标分支，默认 develop。M 模块完成合并 main 时显式传 -Branch main。

.PARAMETER Paths
    本次要提交的路径（文件或目录）。不传时提交全部已跟踪改动（等价 git add -u），
    但不会误带未跟踪的新文件 —— 新文件必须显式列出来，避免把临时文件提交上去。

.PARAMETER Milestone
    里程碑标记：打成里程碑 tag（如 M2 模块完成）。不使用时不传。
    传了会在标准 tag 之外，额外创建一个带 milestone 说明的 tag 记录。

.PARAMETER DryRun
    只做校验与预览，不修改文件、不提交、不推送。

.EXAMPLE
    # 小任务收口：自动把 2.2.17 升到 2.2.18，提交并推到 develop
    .\scripts\release.ps1 -Message "feat(M2/T-M2-07): TaskBudgetGuard 控制闸" -Paths omnisynth-server/src,omnisynth-portal/src

.EXAMPLE
    # 指定版本号，并附带本次改动的新文件
    .\scripts\release.ps1 -Version 2.2.19 -Message "feat(M2/T-M2-08): HITL 强制确认" -Paths omnisynth-server/src/main/java/com/omnisynth/planner/HitlGate.java,omnisynth-portal/src

.EXAMPLE
    # 只预览这次会做什么
    .\scripts\release.ps1 -Message "test" -DryRun
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $false)]
    [string]$Version,

    [Parameter(Mandatory = $true)]
    [string]$Message,

    [Parameter(Mandatory = $false)]
    [string]$Branch = 'develop',

    [Parameter(Mandatory = $false)]
    [string[]]$Paths,

    [Parameter(Mandatory = $false)]
    [switch]$Milestone,

    [Parameter(Mandatory = $false)]
    [switch]$DryRun
)

$ErrorActionPreference = 'Stop'

# ------------------------------------------------------------------
# 0. 定位仓库根目录（脚本放在 scripts/ 下，根目录是其上一级）
# ------------------------------------------------------------------
$RepoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $RepoRoot

$PomFile     = Join-Path $RepoRoot 'omnisynth-server/pom.xml'
$PackageFile = Join-Path $RepoRoot 'omnisynth-portal/package.json'

function Write-Step($text) { Write-Host "`n==> $text" -ForegroundColor Cyan }
function Write-Ok($text)   { Write-Host "    OK  $text" -ForegroundColor Green }
function Write-Warn2($text){ Write-Host "    注意 $text" -ForegroundColor Yellow }

# 统一的失败出口：打印原因后退出码 1，便于人工或 CI 判断
function Stop-Release($reason) {
    Write-Host "`n[中止] $reason" -ForegroundColor Red
    exit 1
}

# ------------------------------------------------------------------
# 1. 读取当前版本（以 pom.xml 为准，再与 package.json 交叉校验）
# ------------------------------------------------------------------
function Get-PomVersion {
    $line = Select-String -Path $PomFile -Pattern '^\s{4}<version>([0-9]+\.[0-9]+\.[0-9]+)</version>$' |
            Select-Object -First 1
    if (-not $line) { return $null }
    return $line.Matches.Groups[1].Value
}

function Get-PackageVersion {
    $line = Select-String -Path $PackageFile -Pattern '"version":\s*"([0-9]+\.[0-9]+\.[0-9]+)"' |
            Select-Object -First 1
    if (-not $line) { return $null }
    return $line.Matches.Groups[1].Value
}

Write-Step '检查当前版本号'
$pomVersion     = Get-PomVersion
$packageVersion = Get-PackageVersion
if (-not $pomVersion)     { Stop-Release "无法从 pom.xml 解析版本号（期望格式：4 空格缩进的 <version>x.y.z</version>）" }
if (-not $packageVersion) { Stop-Release '无法从 package.json 解析版本号' }
Write-Ok "pom.xml        = $pomVersion"
Write-Ok "package.json   = $packageVersion"
if ($pomVersion -ne $packageVersion) {
    Stop-Release "前后端版本号不一致（$pomVersion vs $packageVersion）。请先手动对齐，避免发布出混版镜像。"
}

# ------------------------------------------------------------------
# 2. 计算目标版本：未指定则修订号 +1
# ------------------------------------------------------------------
if ([string]::IsNullOrWhiteSpace($Version)) {
    $parts = $pomVersion.Split('.')
    $Version = '{0}.{1}.{2}' -f $parts[0], $parts[1], ([int]$parts[2] + 1)
    Write-Step "未指定版本号，自动递增：$pomVersion -> $Version"
} else {
    Write-Step "指定版本号：$pomVersion -> $Version"
}

if ($Version -notmatch '^[0-9]+\.[0-9]+\.[0-9]+$') {
    Stop-Release "版本号格式非法：$Version（应为 x.y.z，且不带 v 前缀）"
}
# 必须严格大于当前版本，防止版本号回退
if ([version]$Version -le [version]$pomVersion) {
    Stop-Release "新版本 $Version 必须大于当前版本 $pomVersion"
}
# tag 已存在说明该版本发布过，拒绝重复发布
$existingTag = git tag -l "v$Version"
if ($existingTag) {
    Stop-Release "tag v$Version 已存在，不能重复发布"
}

$Tag = "v$Version"
Write-Ok "目标版本 $Version，tag 为 $Tag"

# ------------------------------------------------------------------
# 3. 校验分支与工作区
# ------------------------------------------------------------------
Write-Step '检查分支与工作区'
$currentBranch = (git rev-parse --abbrev-ref HEAD).Trim()
if ($currentBranch -ne $Branch) {
    Stop-Release "当前分支是 $currentBranch，但要求发布到 $Branch。请先 git checkout $Branch。"
}
Write-Ok "当前分支 $currentBranch"

# 先确认与远端同步，避免推送时才发现落后（落后时提示手动处理，不做自动 rebase）
$upstream = (git rev-parse --abbrev-ref --symbolic-full-name '@{u}' 2>$null)
if ($LASTEXITCODE -eq 0 -and $upstream) {
    $behind = [int](git rev-list --count "HEAD..$upstream").Trim()
    if ($behind -gt 0) {
        Stop-Release "本地落后 $upstream $behind 个提交，请先 git pull --rebase 再发布。"
    }
    Write-Ok "与 $upstream 已同步"
} else {
    Write-Warn2 "分支 $currentBranch 未设置上游，跳过同步检查"
}

# ------------------------------------------------------------------
# 4. 暂存改动
#    有 -Paths 时只暂存指定路径；否则只暂存「已跟踪文件的修改」，不碰未跟踪文件
# ------------------------------------------------------------------
Write-Step '暂存改动'
if ($Paths -and $Paths.Count -gt 0) {
    foreach ($p in $Paths) {
        if (-not (Test-Path $p)) { Stop-Release "路径不存在：$p" }
        git add -- $p
        if ($LASTEXITCODE -ne 0) { Stop-Release "git add 失败：$p" }
    }
    Write-Ok "已暂存指定路径：$($Paths -join ', ')"
} else {
    git add -u
    if ($LASTEXITCODE -ne 0) { Stop-Release 'git add -u 失败' }
    Write-Ok '已暂存所有已跟踪文件的修改（未跟踪文件不会被提交）'
}

# 注意：版本号文件此时还没改，先看一次除版本号之外是否确有改动
$staged = git diff --cached --name-only
if (-not $staged) {
    Write-Warn2 '除版本号外没有其它暂存改动，本次发布将只包含版本号提升'
}

if ($DryRun) {
    Write-Step 'DryRun 预览'
    Write-Host "  将把版本号改为 $Version"
    Write-Host "  将提交信息：$Message ($Tag)"
    Write-Host "  将创建 tag：$Tag"
    Write-Host "  将推送到：origin/$Branch（origin 的所有推送地址，含 Gitee）"
    Write-Host "  将推送 tag：$Tag"
    Write-Host "  暂存文件："
    $staged | ForEach-Object { Write-Host "    - $_" }
    Write-Host "`n[DryRun] 未做任何修改。" -ForegroundColor Yellow
    exit 0
}

# ------------------------------------------------------------------
# 5. 改写两处版本号
#     用正则精确替换，只改目标行，不重排文件其它内容
# ------------------------------------------------------------------
Write-Step '写入版本号'
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
$origPom     = [System.IO.File]::ReadAllText($PomFile, $utf8NoBom)
$origPackage = [System.IO.File]::ReadAllText($PackageFile, $utf8NoBom)

# 记录是否已经提交：提交之后就不能再回滚文件，否则工作区会与提交内容不一致
$committed = $false

try {
    # 只匹配「顶格 4 空格缩进的 version 行」，避开 <parent> 里的 Spring Boot 版本
    # 注意：文件可能是 CRLF 换行，行尾用 \s* 兜住 \r，否则 $ 匹配不上
    $newPom = [regex]::Replace($origPom,
        '(?m)^(\s{4}<version>)[0-9]+\.[0-9]+\.[0-9]+(</version>)\s*$',
        "`${1}$Version`${2}")
    $newPackage = [regex]::Replace($origPackage,
        '("version"\s*:\s*")[0-9]+\.[0-9]+\.[0-9]+(")',
        "`${1}$Version`${2}")

    if ($newPom -eq $origPom -or $newPackage -eq $origPackage) {
        Stop-Release '版本号替换未生效，请检查文件格式是否被改动（缩进/字段名）'
    }

    [System.IO.File]::WriteAllText($PomFile, $newPom, $utf8NoBom)
    [System.IO.File]::WriteAllText($PackageFile, $newPackage, $utf8NoBom)
    Write-Ok "pom.xml      -> $Version"
    Write-Ok "package.json -> $Version"

    # 读回校验，确保写盘结果正确
    if ((Get-PomVersion) -ne $Version -or (Get-PackageVersion) -ne $Version) {
        throw '版本号写盘后回读不一致'
    }

    git add -- $PomFile $PackageFile

    # ------------------------------------------------------------------
    # 6. 提交 + 打附注 tag
    # ------------------------------------------------------------------
    Write-Step '提交并打 tag'
    $fullMessage = "$Message ($Tag)"
    git commit -m $fullMessage
    if ($LASTEXITCODE -ne 0) { throw 'git commit 失败（可能没有需要提交的改动）' }
    $committed = $true
    $commitHash = (git rev-parse --short HEAD).Trim()
    Write-Ok "已提交 $commitHash：$fullMessage"

    git tag -a $Tag -m "$Tag $Message"
    if ($LASTEXITCODE -ne 0) { throw "创建 tag $Tag 失败" }
    Write-Ok "已创建 tag $Tag"

    # 里程碑：额外打一个便于识别的 tag（不带 v 前缀的语义标记）
    if ($Milestone) {
        $milestoneTag = "milestone-$Version"
        git tag -a $milestoneTag -m "里程碑 $Version：$Message"
        Write-Ok "已创建里程碑 tag $milestoneTag"
    }

    # ------------------------------------------------------------------
    # 7. 推送分支 + tag
    #    分支和 tag 都显式推送，且不带 --tags：
    #    双远程（origin 的 pushurl 同时指向 GitHub 与 Gitee）下不误推历史遗留 tag，
    #    也保证 vX.Y.Z 与 milestone 标记在两个远程上成对出现，不会只同步分支漏掉版本号。
    # ------------------------------------------------------------------
    Write-Step '推送远端'
    git push origin $Branch
    if ($LASTEXITCODE -ne 0) { throw "推送分支 $Branch 失败（网络或权限问题，可稍后重试 git push origin $Branch）" }
    Write-Ok "已推送 origin/$Branch（含所有已配置的推送地址）"

    git push origin $Tag
    if ($LASTEXITCODE -ne 0) { throw "推送 tag $Tag 失败（可稍后重试 git push origin $Tag）" }
    Write-Ok "已推送 tag $Tag"

    if ($Milestone) {
        git push origin "milestone-$Version"
        if ($LASTEXITCODE -ne 0) { throw "推送里程碑 tag milestone-$Version 失败（可稍后重试）" }
        Write-Ok "已推送里程碑 tag milestone-$Version"
    }

    # 推送后回读：确认 tag 在各远程真实落地，避免「本地有 tag、远端没有」的静默漏推
    Write-Step '回读校验 tag'
    $remoteUrls = @(git remote get-url --all --push origin)
    foreach ($remoteUrl in $remoteUrls) {
        # 从 URL 中提取 host/仓库 用于可读输出（形如 github.com/Ldw-code-tech/omnisynth-agent-platform）
        $remoteLabel = ($remoteUrl -replace '^https://', '' -replace '\.git$', '') -replace '^[^@/]+@[^:]+:', ''
        $remoteTags = @(git ls-remote --tags $remoteUrl "refs/tags/$Tag" 2>$null | ForEach-Object {
            if ($_ -match 'refs/tags/(.+?)(\^\{\})?$') { $matches[1] }
        })
        if ($remoteTags -contains $Tag) {
            Write-Ok "$remoteLabel 已包含 tag $Tag"
        } else {
            Write-Warn2 "$remoteLabel 未查到 tag $Tag，请手动执行：git push $remoteUrl $Tag"
        }
    }

    Write-Host "`n[发布完成] $Version 已上线到 origin/$Branch，tag $Tag" -ForegroundColor Green
    Write-Host "  提交：$commitHash"
    Write-Host "  tag ：$Tag"
    Write-Host "  推送地址：$($remoteUrls -join ' , ')"
}
catch {
    Write-Host "`n[失败] $($_.Exception.Message)" -ForegroundColor Red
    if ($committed) {
        # 已提交：绝不能回滚文件，否则工作区与提交内容不一致。
        # 只提示补救动作，由用户重试推送即可（提交与 tag 都还在本地）。
        Write-Host "  提交 $commitHash 与 tag $Tag 已存在于本地，仅推送失败。" -ForegroundColor Yellow
        Write-Host "  重试推送：git push origin $Branch ; git push origin $Tag" -ForegroundColor Yellow
        Write-Host '  若确认本次要放弃发布，可手动执行：git tag -d <tag> ; git reset --soft HEAD~1' -ForegroundColor Yellow
    } else {
        # 未提交：恢复版本号文件、撤销暂存，避免留下「版本号改了但没提交」的脏状态
        [System.IO.File]::WriteAllText($PomFile, $origPom, $utf8NoBom)
        [System.IO.File]::WriteAllText($PackageFile, $origPackage, $utf8NoBom)
        git reset -q -- $PomFile $PackageFile
        Write-Host '  已恢复原版本号，未提交的暂存改动保持不变。' -ForegroundColor Yellow
    }
    exit 1
}
