#!/usr/bin/env bash
#
# 启动语音陪伴机器人的本地环境（ChromaDB → 云端后端）。
#
# 这是 core/scripts/start.ps1 的跨平台版本：PowerShell 脚本只在 Windows 上可用，
# 而 macOS / Linux 的学员同样需要一条能跑起来的路。
#
# 启动顺序是固定的：先起 ChromaDB，再起后端。
# Chroma 必须先于后端起来 —— 后端启动时会做一次 Chroma 连通性检查，
# Chroma 没就绪会让后端启动失败。
#
# 用法：
#   bash core/scripts/start.sh
#   SKIP_CHROMA=1 bash core/scripts/start.sh      # 假定 Chroma 已在运行
#   SKIP_BACKEND=1 bash core/scripts/start.sh     # 只起 Chroma
#
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CORE_ROOT="$(dirname "$SCRIPT_DIR")"
PROJECT_ROOT="$(dirname "$CORE_ROOT")"
CLOUD_ROOT="$CORE_ROOT/cloud"

CHROMA_HOST="${CHROMA_HOST:-127.0.0.1}"
CHROMA_PORT="${CHROMA_PORT:-8765}"
CHROMA_HEALTH_URI="http://${CHROMA_HOST}:${CHROMA_PORT}/api/v2/version"
BACKEND_PORT="${BACKEND_PORT:-8080}"
BACKEND_HEALTH_URI="http://127.0.0.1:${BACKEND_PORT}/api/health"

export VOICE_CHROMA_BASE_URL="http://${CHROMA_HOST}:${CHROMA_PORT}"

# 解析 Python：环境变量 → PATH。解析不到就明确报错，不用空值继续执行。
resolve_python() {
    if [[ -n "${VOICE_PYTHON:-}" && -x "${VOICE_PYTHON}" ]]; then
        echo "${VOICE_PYTHON}"
        return 0
    fi
    if command -v python3 >/dev/null 2>&1; then
        command -v python3
        return 0
    fi
    if command -v python >/dev/null 2>&1; then
        command -v python
        return 0
    fi
    echo "找不到 Python 解释器。请把 python3 加入 PATH，或设置 VOICE_PYTHON。" >&2
    return 1
}

# 轮询等待某个地址返回 200。
wait_for_http_ok() {
    local uri="$1" timeout="${2:-60}" interval="${3:-2}" deadline
    deadline=$(( $(date +%s) + timeout ))
    while [[ $(date +%s) -lt $deadline ]]; do
        if curl -fsS --max-time 3 "$uri" >/dev/null 2>&1; then
            return 0
        fi
        sleep "$interval"
    done
    return 1
}

PYTHON_BIN="$(resolve_python)"

if [[ "${SKIP_CHROMA:-0}" != "1" ]]; then
    echo "=== 启动 ChromaDB ==="
    if command -v chroma >/dev/null 2>&1; then
        mkdir -p "$PROJECT_ROOT/data/chroma"
        nohup chroma run --path "$PROJECT_ROOT/data/chroma" --host "$CHROMA_HOST" \
            --port "$CHROMA_PORT" \
            >"$PROJECT_ROOT/data/chroma.stdout.log" 2>&1 &
    else
        echo "找不到 chroma 可执行文件。请先 pip install chromadb。" >&2
        exit 2
    fi

    echo "等待 ChromaDB 就绪..."
    if ! wait_for_http_ok "$CHROMA_HEALTH_URI" 60; then
        echo "ChromaDB 在 60 秒内未就绪（$CHROMA_HEALTH_URI）。" >&2
        exit 2
    fi
    echo "ChromaDB 已就绪：$CHROMA_HEALTH_URI"
else
    echo "跳过 ChromaDB 启动（假定已在运行）"
fi

if [[ "${SKIP_BACKEND:-0}" == "1" ]]; then
    echo "跳过云端后端启动"
    echo "端侧模拟端请手动运行（在仓库根目录）："
    echo "  $PYTHON_BIN -m core.edge.simulator --url ws://127.0.0.1:${BACKEND_PORT}/voice/uplink"
    exit 0
fi

echo ""
echo "=== 启动云端后端 ==="

if command -v mvn >/dev/null 2>&1; then
    MVN="$(command -v mvn)"
elif [[ -n "${MAVEN_HOME:-}" && -x "${MAVEN_HOME}/bin/mvn" ]]; then
    MVN="${MAVEN_HOME}/bin/mvn"
else
    echo "找不到 mvn。请把 Maven 加入 PATH，或设置 MAVEN_HOME。" >&2
    exit 2
fi

LOG_DIR="$CLOUD_ROOT/logs"
mkdir -p "$LOG_DIR"

(
    cd "$CLOUD_ROOT"
    nohup "$MVN" spring-boot:run >"$LOG_DIR/backend.out.log" 2>"$LOG_DIR/backend.err.log" &
    echo $! >"$LOG_DIR/backend.pid"
)

echo "云端后端进程已启动（PID $(cat "$LOG_DIR/backend.pid")）"
echo "等待后端就绪..."
if ! wait_for_http_ok "$BACKEND_HEALTH_URI" 180; then
    echo "云端后端在 180 秒内未就绪（$BACKEND_HEALTH_URI）。请检查日志：$LOG_DIR/backend.out.log" >&2
    exit 2
fi
echo "云端后端已就绪：$BACKEND_HEALTH_URI"

echo ""
echo "启动完成。端侧模拟端请手动运行（在仓库根目录）："
echo "  $PYTHON_BIN -m core.edge.simulator --url ws://127.0.0.1:${BACKEND_PORT}/voice/uplink"
