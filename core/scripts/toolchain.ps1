<#
.SYNOPSIS
    解析本机工具链位置（Python / JDK / Maven / Chroma）。

.DESCRIPTION
    解析优先级固定为三层：
    1. **环境变量**（显式指定，最高优先）；
    2. **PATH**（`Get-Command` 能找到的命令）；
    3. **已知安装位置**（最后兜底，可用 `-FallbackPaths` 追加）。

    为什么集中在一处：同一段回退路径原先散落在 start / eval / chroma 三个脚本里，
    改一处漏两处就会出现「start 能用、eval 不能用」这类与代码无关的假故障，
    而报错信息看起来像是代码坏了。

    **解析失败必须明确报错，不得返回空值继续执行**：
    用空路径去拼命令行，错误会在很远的地方以一个不相干的异常出现。

.NOTES
    本文件由其它脚本 dot-source 使用，不单独执行。
#>

# 已知安装位置的共享兜底表。可通过环境变量覆盖，无需改代码。
$script:VoiceFallbackPython = @(
    'F:\tools\python313\python.exe'
)
$script:VoiceFallbackJavaHome = @(
    'F:\tools\jdk21\jdk-21.0.13+9'
)
$script:VoiceFallbackMaven = @(
    'D:\apache-maven-3.9.2\apache-maven-3.9.2\bin\mvn.cmd'
)

<#
.SYNOPSIS
    解析一个可执行文件的位置。
.PARAMETER Command
    命令名（如 'python'）。
.PARAMETER FallbackPaths
    已知安装位置，按顺序尝试。
.PARAMETER Hint
    解析失败时给出的修复建议。
.OUTPUTS
    可执行文件的完整路径。
#>
function Resolve-VoiceExecutable {
    param(
        [Parameter(Mandatory = $true)][string]$Command,
        [string[]]$FallbackPaths = @(),
        [string]$Hint = ''
    )

    $resolved = Get-Command $Command -ErrorAction SilentlyContinue
    if ($null -ne $resolved) {
        return $resolved.Source
    }

    foreach ($candidate in $FallbackPaths) {
        if (-not [string]::IsNullOrWhiteSpace($candidate) -and (Test-Path $candidate)) {
            return $candidate
        }
    }

    $message = "找不到 $Command。请把它加入 PATH，或设置对应的环境变量。"
    if (-not [string]::IsNullOrWhiteSpace($Hint)) {
        $message = "$message`n    $Hint"
    }
    throw $message
}

<#
.SYNOPSIS
    解析 Python 解释器。
.OUTPUTS
    解释器完整路径。
#>
function Resolve-VoicePython {
    $fallbacks = @()
    if (-not [string]::IsNullOrWhiteSpace($env:VOICE_PYTHON)) {
        $fallbacks += $env:VOICE_PYTHON
    }
    $fallbacks += $script:VoiceFallbackPython
    return Resolve-VoiceExecutable -Command 'python' -FallbackPaths $fallbacks `
        -Hint '或设置 $env:VOICE_PYTHON 指向解释器（需要 3.10+）。'
}

<#
.SYNOPSIS
    解析 JDK 根目录（不是 java.exe）。
.DESCRIPTION
    先看 JAVA_HOME；没有则从 PATH 上的 java 反推（java 位于 <home>\bin\java.exe）。
.OUTPUTS
    JDK 根目录。
#>
function Resolve-VoiceJavaHome {
    if (-not [string]::IsNullOrWhiteSpace($env:JAVA_HOME) -and
        (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) {
        return $env:JAVA_HOME
    }

    $java = Get-Command java -ErrorAction SilentlyContinue
    if ($null -ne $java) {
        # java.exe 在 <home>\bin\ 下，回退两级得到根目录。
        $derivedHome = Split-Path -Parent (Split-Path -Parent $java.Source)
        if (Test-Path (Join-Path $derivedHome 'bin\java.exe')) {
            return $derivedHome
        }
    }

    foreach ($candidate in $script:VoiceFallbackJavaHome) {
        if (Test-Path (Join-Path $candidate 'bin\java.exe')) {
            return $candidate
        }
    }

    throw ("找不到可用的 JDK（需要 21）。`n" +
        "    请设置 `$env:JAVA_HOME 指向 JDK 21 根目录。")
}

<#
.SYNOPSIS
    解析 Maven 命令。
.OUTPUTS
    mvn 可执行文件完整路径。
#>
function Resolve-VoiceMaven {
    $fallbacks = @()
    if (-not [string]::IsNullOrWhiteSpace($env:MAVEN_HOME)) {
        $fallbacks += (Join-Path $env:MAVEN_HOME 'bin\mvn.cmd')
    }
    $fallbacks += $script:VoiceFallbackMaven
    return Resolve-VoiceExecutable -Command 'mvn' -FallbackPaths $fallbacks `
        -Hint '或设置 $env:MAVEN_HOME 指向 Maven 安装目录。'
}

<#
.SYNOPSIS
    解析 chroma 可执行文件。
.OUTPUTS
    chroma 可执行文件完整路径。
#>
function Resolve-VoiceChroma {
    $fallbacks = @()
    if (-not [string]::IsNullOrWhiteSpace($env:VOICE_CHROMA_EXE)) {
        $fallbacks += $env:VOICE_CHROMA_EXE
    }
    # 与 Python 解释器同目录时，chroma 在 Scripts\ 下（Windows）或 bin/ 下（类 Unix）。
    try {
        $python = Resolve-VoicePython
        $pythonDir = Split-Path -Parent $python
        $fallbacks += (Join-Path $pythonDir 'Scripts\chroma.exe')
        $fallbacks += (Join-Path $pythonDir 'chroma')
    } catch {
        # Python 也解析不到时，继续尝试剩余兜底路径；最终由下面的报错统一说明。
    }

    return Resolve-VoiceExecutable -Command 'chroma' -FallbackPaths $fallbacks `
        -Hint '或先安装：python -m pip install chromadb，并设置 $env:VOICE_CHROMA_EXE。'
}
