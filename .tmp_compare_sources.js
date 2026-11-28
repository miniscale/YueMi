const fs = require('fs');
const files = process.argv.slice(2);
const queries = ['showBrowser', 'webView', 'openVideoPlayer', 'openUrl', 'java.open', '评论', '段评', '章评', '注释', '上传', 'cookie', 'token', 'xGod', 'okhttp', 'base64Encode'];
for (const file of files) {
  const source = fs.readFileSync(file, 'utf8');
  const data = JSON.parse(source);
  console.log('\nFILE ' + file);
  console.log('keys ' + Object.keys(data).join(','));
  for (const key of ['bookSourceUrl', 'bookUrlPattern', 'customButton', 'enabledCookieJar', 'eventListener', 'loginUrl', 'ruleSearch', 'ruleBookInfo', 'ruleChapterList', 'ruleContent', 'ruleExplore', 'ruleToc', 'ruleReview']) {
    if (!(key in data)) continue;
    const value = data[key];
    if (typeof value === 'string') console.log(key + ' len=' + value.length + ' preview=' + value.slice(0, 160).replace(/\\n/g, ' '));
    else console.log(key + ' ' + JSON.stringify(value));
  }
  for (const query of queries) {
    const count = source.toLowerCase().split(query.toLowerCase()).length - 1;
    console.log(query + ' ' + count);
  }
}
