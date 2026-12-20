// Dev tool: evaluate JS in the app WebView on the emulator (needs: adb forward tcp:9333 localabstract:webview_devtools_remote_<pid>)
// usage: node tools/ev.mjs "<expression>"
const list = await (await fetch('http://localhost:9333/json')).json();
const ws = new WebSocket(list[0].webSocketDebuggerUrl);
ws.onopen = () => ws.send(JSON.stringify({ id: 1, method: 'Runtime.evaluate', params: { expression: process.argv[2], awaitPromise: true, returnByValue: true } }));
ws.onmessage = m => { const d = JSON.parse(m.data); if (d.id === 1) { console.log(JSON.stringify(d.result.result.value ?? d.result)); ws.close(); process.exit(0); } };
