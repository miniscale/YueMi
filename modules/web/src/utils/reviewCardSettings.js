// The server serializes revision immediately after v. Keep Long values as strings
// while editing so JavaScript cannot round the optimistic-lock version.
export function decodeSnapshot(raw) {
  if (!/^\{"v":1,"revision":(?:0|[1-9][0-9]*),/.test(raw)) throw new Error('卡片设置版本格式无效')
  return JSON.parse(raw.replace(/"revision":([0-9]+),/, '"revision":"$1",'))
}

export function encodeSnapshot(snapshot) {
  if (!/^(0|[1-9][0-9]*)$/.test(snapshot.revision)) throw new Error('卡片设置版本格式无效')
  return JSON.stringify(snapshot).replace(/"revision":"([0-9]+)"/, '"revision":$1')
}
