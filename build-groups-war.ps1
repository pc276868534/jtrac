# ============================================================================
#  JTrac 用户组改造版 · 一键构建脚本
#  用途：把 src 源码编译成 Java 8 字节码，替换进原版 war，产出可部署的 war
#  用法：pwsh -File build-groups-war.ps1 -BaseWar <原版/现网 war> -Version 2.3.3-hut.1
#  依赖：JDK（javac 支持 --release 8，实测 JDK 26 可用）、无需 Maven
#  说明：
#    * 依赖 jar 直接复用 war 内的 WEB-INF/lib，另需 servlet-api（放在 extra/ 目录）
#    * 上一版 war 里存在、本次编译产物里没有的 class 会被补回，避免误删（如第三方补丁类）
#    * jtrac-version.properties 是 Maven 过滤资源，必须由本脚本重新生成
# ============================================================================
param(
    [Parameter(Mandatory = $true)][string]$BaseWar,
    [Parameter(Mandatory = $true)][string]$Version,
    [string]$SourceDir = "src",
    [string]$WorkDir = "work",
    [string]$OutWar = ""
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root
if (-not $OutWar) { $OutWar = Join-Path $root ("dist\jtrac-groups-$Version.war") }
if (-not [IO.Path]::IsPathRooted($WorkDir)) { $WorkDir = Join-Path $root $WorkDir }

function Step($m) { Write-Host "==> $m" }

# ---- 0. 准备目录 ----
foreach ($d in @($WorkDir, (Join-Path $WorkDir "classes"), (Join-Path $root "dist"))) {
    if (-not (Test-Path $d)) { New-Item -ItemType Directory -Force -Path $d | Out-Null }
}
$warDir = Join-Path $WorkDir "warpack"
if (Test-Path $warDir) { Remove-Item $warDir -Recurse -Force }
Add-Type -AssemblyName System.IO.Compression.FileSystem
Step "解包基准 war：$BaseWar"
[IO.Compression.ZipFile]::ExtractToDirectory((Resolve-Path $BaseWar), $warDir)

# ---- 0b. 事务白名单补丁 ----
# JTrac 的事务属性只让 store*/update*/remove*/bulkUpdate* 开写，其余是只读。
# 组同步 syncUserGroup 目前只从内部调用（不经过 AOP 代理），但将来 LDAP 同步或
# 运维脚本从外部调用就会撞 "read-only mode"。这里把配置补上，避免以后再踩。
$acFile = Join-Path $warDir "WEB-INF\applicationContext.xml"
if (Test-Path -LiteralPath $acFile) {
    $ac = [IO.File]::ReadAllText($acFile)
    if ($ac -notmatch 'key="sync\*"') {
        $ac = $ac -replace '(<prop key="bulkUpdate\*">[^<]*</prop>)', "`$1`r`n                    <prop key=`"sync*`">PROPAGATION_REQUIRED</prop>"
        [IO.File]::WriteAllText($acFile, $ac, (New-Object Text.UTF8Encoding($false)))
        Write-Host "    已补事务白名单：sync* -> PROPAGATION_REQUIRED"
    } else {
        Write-Host "    事务白名单已含 sync*，跳过"
    }
}

# ---- 1. 编译 ----
Step "编译源码（--release 8）"
$jars = (Get-ChildItem (Join-Path $warDir "WEB-INF\lib") -Filter *.jar).FullName
$extra = Join-Path $root "extra"
if (Test-Path $extra) { $jars += (Get-ChildItem $extra -Filter *.jar).FullName }
$cp = ($jars -join ';').Replace('\', '/')
$classesDir = Join-Path $WorkDir "classes"
if (Test-Path $classesDir) { Remove-Item $classesDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $classesDir | Out-Null
$srcRoot = Join-Path $root "$SourceDir\src\main\java"
$srcs = Get-ChildItem $srcRoot -Recurse -Filter *.java
$srcList = Join-Path $WorkDir "sources.txt"
Set-Content $srcList ($srcs | ForEach-Object { $_.FullName.Replace('\', '/') }) -Encoding UTF8
& javac --release 8 -nowarn -encoding UTF-8 -cp $cp -d $classesDir.Replace('\', '/') "@$srcList"
if ($LASTEXITCODE -ne 0) { throw "javac 失败，退出码 $LASTEXITCODE" }
Write-Host ("    编译 class 数：" + (Get-ChildItem $classesDir -Recurse -Filter *.class).Count)

# ---- 2. 拷贝非 java 资源（页面模板等）与资源目录 ----
Step "拷贝页面模板与资源"
Get-ChildItem $srcRoot -Recurse -File | Where-Object { $_.Extension -ne '.java' } | ForEach-Object {
    $rel = $_.FullName.Substring($srcRoot.Length + 1)
    if ($_.Name -in @('.DS_Store', '.jtrac-init.properties.swp')) { return }
    $dest = Join-Path $classesDir $rel
    New-Item -ItemType Directory -Force -Path (Split-Path $dest) | Out-Null
    Copy-Item $_.FullName $dest -Force
}
Copy-Item (Join-Path $root "$SourceDir\src\main\resources\*") $classesDir -Force -Recurse

# ---- 3. 补回上一版 war 独有 class ----
Step "补回基准 war 独有的 class"
$oldClasses = Join-Path $warDir "WEB-INF\classes"
$restored = 0
Get-ChildItem $oldClasses -Recurse -File | ForEach-Object {
    if ($_.Name -eq '.jtrac-init.properties.swp') { return }
    $rel = $_.FullName.Substring($oldClasses.Length + 1)
    $dest = Join-Path $classesDir $rel
    if (-not (Test-Path -LiteralPath $dest)) {
        New-Item -ItemType Directory -Force -Path (Split-Path $dest) | Out-Null
        Copy-Item $_.FullName $dest -Force
        $restored++
        Write-Host "    restored: $rel"
    }
}
Write-Host "    补回文件数：$restored"

# ---- 4. 生成版本信息（Maven 过滤资源的替代） ----
Step "写入 jtrac-version.properties"
$ver = "version=$Version`ntimestamp=" + (Get-Date -Format 'yyyy-MM-dd HH:mm') + " CST`n"
[IO.File]::WriteAllText((Join-Path $classesDir "jtrac-version.properties"), $ver, (New-Object Text.UTF8Encoding($false)))

# ---- 5. 替换 classes 并重新打包 ----
Step "替换 WEB-INF/classes 并打包"
Remove-Item (Join-Path $warDir "WEB-INF\classes") -Recurse -Force
Copy-Item $classesDir (Join-Path $warDir "WEB-INF\classes") -Recurse
if (Test-Path $OutWar) { Remove-Item $OutWar -Force }
[IO.Compression.ZipFile]::CreateFromDirectory($warDir, $OutWar, [IO.Compression.CompressionLevel]::Optimal, $false)

$fi = Get-Item $OutWar
Step ("完成：" + $fi.FullName)
Write-Host ("    大小 {0:N1} MB  MD5 {1}" -f ($fi.Length / 1MB), (Get-FileHash $OutWar -Algorithm MD5).Hash)
