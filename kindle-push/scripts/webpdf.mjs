// Capture the rendered page from an isolated local Chrome profile.
import { spawn } from 'node:child_process';
import { writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const [url, directory] = process.argv.slice(2);
const browser = process.env.CHROME_BIN || (process.platform === 'darwin'
  ? '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome' : 'google-chrome');
const chrome = spawn(browser, [
  '--headless', '--no-first-run', '--no-default-browser-check', '--disable-background-networking',
  '--remote-debugging-pipe', '--user-data-dir=' + join(directory, 'browser'), 'about:blank'
], { stdio: ['ignore', 'ignore', 'ignore', 'pipe', 'pipe'] });
const pending = new Map();
let nextId = 0;
let buffer = '';
let sessionId;
let documentError;
let pageLoaded;
const loaded = new Promise(resolve => { pageLoaded = resolve; });
function call(method, params = {}) {
  return new Promise((resolve, reject) => {
    const id = ++nextId;
    pending.set(id, {resolve, reject});
    chrome.stdio[3].write(JSON.stringify({ id, method, params, sessionId }) + '\0');
  });
}
chrome.stdio[4].setEncoding('utf8');
chrome.stdio[4].on('data', chunk => {
  buffer += chunk;
  let end;
  while ((end = buffer.indexOf('\0')) >= 0) {
    const msg = JSON.parse(buffer.slice(0, end));
    buffer = buffer.slice(end + 1);
    if (pending.has(msg.id)) {
      const {resolve, reject} = pending.get(msg.id);
      pending.delete(msg.id);
      if (msg.error) reject(new Error(msg.error.message));
      else resolve(msg.result);
    } else if (msg.method === 'Page.loadEventFired') {
      pageLoaded();
    } else if (msg.method === 'Network.responseReceived' && msg.params.type === 'Document' &&
               msg.params.frameId === mainFrame && msg.params.response.status >= 400) {
      documentError = 'HTTP ' + msg.params.response.status;
    }
  }
});
let mainFrame;
const timeout = setTimeout(() => { chrome.kill(); process.exit(2); }, 75000);
try {
  const {targetId} = await call('Target.createTarget', {url:'about:blank'});
  sessionId = (await call('Target.attachToTarget', {targetId, flatten:true})).sessionId;
  await call('Page.enable');
  await call('Network.enable');
  mainFrame = (await call('Page.getFrameTree')).frameTree.frame.id;
  await call('Emulation.setDeviceMetricsOverride', {width:768, height:1024, deviceScaleFactor:1, mobile:false});
  const navigation = await call('Page.navigate', {url});
  if (navigation.errorText || navigation.isDownload) throw new Error(navigation.errorText || '下载链接请使用 --raw');
  await loaded;
  if (documentError) throw new Error(documentError);
  // Print local documents with the entire table and code block inside the
  // page. On the reader there is no scrolling within an individual page.
  if (url.startsWith('file:')) {
    const css = `@media print {
      .scroll { overflow:visible !important; }
      table, svg, img { min-width:0 !important; max-width:100% !important; }
      .scroll table { width:100%; font-size:14px; }
      th, td { white-space:normal !important; overflow-wrap:anywhere; padding:9px 8px 9px 0; }
      pre, pre code { white-space:pre-wrap !important; overflow-wrap:anywhere; word-break:break-word; overflow:visible; }
      pre { font-size:13px; padding:12px; }
      code, a { overflow-wrap:anywhere; }
      h2, h3, h4 { break-after:avoid; margin-top:32px; }
      p, li { orphans:2; widows:2; }
    }`;
    await call('Runtime.evaluate', {
      expression: 'document.head.appendChild(document.createElement("style")).textContent=' + JSON.stringify(css)
    });
  }
  const content = await call('Runtime.evaluate', {
    expression: '(async()=>{await document.fonts.ready;await new Promise(r=>setTimeout(r,750));return {title:document.title,body:document.body.innerText.length,images:document.images.length}})()',
    awaitPromise:true, returnByValue:true
  });
  const page = content.result.value;
  if (!page || (!page.body && !page.images) || /just a moment|access denied|security verification/i.test(page.title)) {
    throw new Error('页面空白或需要验证，请发送已保存的文件');
  }
  const {data} = await call('Page.printToPDF', {
    paperWidth:6, paperHeight:8, marginTop:0.26, marginBottom:0.26, marginLeft:0.26, marginRight:0.26,
    printBackground:true, displayHeaderFooter:false, preferCSSPageSize:false
  });
  await writeFile(join(directory, 'page.pdf'), Buffer.from(data, 'base64'));
  console.log(page.title || (url.startsWith('file:') ? fileURLToPath(url).split('/').pop().replace(/\.html?$/i, '') : ''));
} catch (e) {
  console.error(e.message);
  process.exitCode = 1;
} finally {
  clearTimeout(timeout);
  chrome.kill();
}
