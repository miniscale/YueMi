#!/usr/bin/env bash

# 所有下载先落入暂存目录；只有 HTTP 与内容校验均通过才发布版本和成功标记。
cronet_update() (
    set -euo pipefail
    local branch=${1:-Stable}
    local max_offset=${2:-3}
    : "${GITHUB_ENV:?Unexpected github workflow environment}"
    : "${GITHUB_WORKSPACE:?Missing workspace}"
    [[ $max_offset =~ ^[0-9]+$ ]] || return 1
    local stage
    stage=$(mktemp -d "$GITHUB_WORKSPACE/.cronet-update.XXXXXX")
    trap 'rm -rf "$stage"' EXIT

    local properties="$GITHUB_WORKSPACE/gradle.properties"
    local rules="$GITHUB_WORKSPACE/app/cronet-proguard-rules.pro"
    local log="$GITHUB_WORKSPACE/app/src/main/assets/web/help/md/updateLog.md"
    local current version main_version status offset jar_url
    local python=${CRONET_PYTHON:-python3}
    current=$(sed -n 's/^CronetVersion=//p' "$properties")
    [[ $current =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]] || return 1

    for ((offset=0; offset<=max_offset; offset++)); do
        curl --fail --silent --show-error --location --connect-timeout 30 --max-time 180 \
            "https://chromiumdash.appspot.com/fetch_releases?channel=$branch&platform=Android&num=1&offset=$offset" \
            --output "$stage/releases.json"
        version=$(jq -er '.[0].version' "$stage/releases.json")
        [[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]] || return 1
        jar_url="https://storage.googleapis.com/chromium-cronet/android/$version/Release/cronet/cronet_api.jar"
        # 只有确认不存在才偏移重试；连接失败及其他 HTTP 状态直接失败。
        status=$(curl --silent --show-error --location --connect-timeout 30 --max-time 180 \
            --write-out '%{http_code}' "$jar_url" --output "$stage/api.jar")
        if [[ $status == 404 ]]; then
            continue
        fi
        [[ $status == 200 ]] || return 1
        break
    done
    [[ $status == 200 ]] || { echo 'Cronet artifact retries exhausted' >&2; return 1; }

    # 拒绝错误页、截断 ZIP 和不含 Cronet API 的归档，不只依赖 HTTP 200。
    local jar_path="$stage/api.jar"
    if command -v cygpath >/dev/null 2>&1; then jar_path=$(cygpath -m "$jar_path"); fi
    "$python" -c 'import sys, zipfile; z = zipfile.ZipFile(sys.argv[1]); assert z.testzip() is None; assert "org/chromium/net/CronetEngine.class" in z.namelist()' "$jar_path"

    if [[ $current == "$version" || $(printf '%s\n' "$current" "$version" | sort -V | head -n1) == "$version" ]]; then
        return 0
    fi
    main_version="${version%%.*}.0.0.0"
    curl --fail --silent --show-error --location --connect-timeout 30 --max-time 180 \
        "https://raw.githubusercontent.com/chromium/chromium/$version/components/cronet/android/cronet_combined_impl_native_proguard_golden.cfg" \
        --output "$stage/rules.pro"
    [[ -s "$stage/rules.pro" ]] || return 1
    # 上游产物应包含 Cronet 保留规则；HTML、JSON 错误页和空响应不应进入仓库。
    ! grep -Eiq '<(!doctype|html|body)|^[[:space:]]*[{\[]' "$stage/rules.pro" || return 1
    grep -Eq '^[[:space:]]*-keep[^[:space:]]*[[:space:]].*(org\.chromium|android\.net)' "$stage/rules.pro" || return 1

    sed "s/^CronetVersion=.*/CronetVersion=$version/; s/^CronetMainVersion=.*/CronetMainVersion=$main_version/" \
        "$properties" > "$stage/gradle.properties"
    grep -q "^CronetMainVersion=$main_version$" "$stage/gradle.properties"
    sed "s/## cronet版本: .*/## cronet版本: $version/" "$log" > "$stage/updateLog.md"
    # 所有远端材料与本地候选均已就绪后才触碰目标。
    mv "$stage/rules.pro" "$rules"
    mv "$stage/gradle.properties" "$properties"
    mv "$stage/updateLog.md" "$log"
    {
        printf 'PR_TITLE=Bump cronet from %s to %s\n' "$current" "$version"
        printf 'PR_BODY=Changes in the [Git log](https://chromium.googlesource.com/chromium/src/+log/%s..%s)\n' "$current" "$version"
        printf 'cronet=ok\n'
    } >> "$GITHUB_ENV"
)

cronet_update "$@"
