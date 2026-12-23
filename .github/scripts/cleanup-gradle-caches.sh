#!/usr/bin/env bash

# 仅按完整 cache key 和当前 ref 删除本次运行创建的缓存。
# 查询或删除失败只告警，不能改写构建 job 的结论。
set -uo pipefail

api_base="repos/${GITHUB_REPOSITORY}/actions/caches"
run_marker="-run-${GITHUB_RUN_ID}-attempt-${GITHUB_RUN_ATTEMPT}-"

if [[ "$#" -eq 0 ]]; then
  echo "::warning::未提供精确的 Gradle Actions cache key，跳过清理。"
  exit 0
fi

for cache_key in "$@"; do
  if [[ "${cache_key}" != *"${run_marker}"* ]]; then
    echo "::warning::cache key 不含本次运行标识，拒绝清理：${cache_key}"
    continue
  fi

  cache_ids=""
  if ! cache_ids="$(gh api --paginate \
    --method GET \
    -H 'X-GitHub-Api-Version: 2022-11-28' \
    -f "ref=${GITHUB_REF}" \
    -f "key=${cache_key}" \
    "${api_base}" | jq -r \
      --arg cache_key "${cache_key}" \
      --arg cache_ref "${GITHUB_REF}" \
      '.actions_caches[]? | select(.key == $cache_key and .ref == $cache_ref) | .id' 2>&1)"; then
    echo "::warning::无法查询本次运行的 Gradle Actions 缓存，跳过该 key：${cache_key}（${cache_ids}）"
    continue
  fi

  if [[ -z "${cache_ids}" ]]; then
    echo "没有找到精确匹配的 Gradle Actions 缓存：${cache_key}"
    continue
  fi

  while IFS= read -r cache_id; do
    [[ -z "${cache_id}" ]] && continue
    if [[ ! "${cache_id}" =~ ^[0-9]+$ ]]; then
      echo "::warning::API 返回无效 cache id，拒绝删除：${cache_id}"
      continue
    fi

    if gh api --method DELETE \
      -H 'X-GitHub-Api-Version: 2022-11-28' \
      "${api_base}/${cache_id}" >/dev/null 2>&1; then
      echo "已删除本次运行的 Gradle Actions 缓存：${cache_id}"
    else
      echo "::warning::删除本次运行的 Gradle Actions 缓存失败：${cache_id}"
    fi
  done <<< "${cache_ids}"
done

exit 0
