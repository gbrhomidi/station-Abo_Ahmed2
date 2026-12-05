'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const activity = fs.readFileSync(
  path.join(__dirname, 'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/MapPickerActivity.kt'),
  'utf8'
);

assert.match(activity, /allowFileAccess\s*=\s*true/, 'android_asset loading must remain available');
assert.match(activity, /allowFileAccessFromFileURLs\s*=\s*false/, 'file-origin scripts must not read other local files');
assert.match(activity, /allowUniversalAccessFromFileURLs\s*=\s*false/, 'file-origin scripts must not access arbitrary origins');
assert.match(activity, /allowContentAccess\s*=\s*false/, 'content-provider access must be disabled');
assert.match(activity, /mixedContentMode\s*=\s*WebSettings\.MIXED_CONTENT_NEVER_ALLOW/, 'mixed content must be blocked');
assert.match(activity, /safeBrowsingEnabled\s*=\s*true/, 'Safe Browsing must be enabled');
assert.match(activity, /onGeolocationPermissionsShowPrompt[\s\S]*?callback\?\.invoke\(origin, false, false\)/, 'WebView geolocation prompts must be explicitly denied');
assert.match(activity, /uri\.scheme\s*==\s*"file"/, 'trusted map page must use the local file scheme');
assert.match(activity, /uri\.path\s*==\s*"\/android_asset\/map_picker\.html"/, 'only the bundled map entry point may host the bridge');
assert.match(activity, /override fun shouldOverrideUrlLoading\(view: WebView\?, request:/, 'modern navigation callback must enforce the allowlist');
assert.match(activity, /override fun shouldOverrideUrlLoading\(view: WebView\?, url: String\?\)/, 'legacy navigation callback must enforce the allowlist');
assert.match(activity, /override fun onPageStarted\([\s\S]*?if \(!isTrustedMapAssetUrl\(url\)\)/, 'unexpected top-level navigation must be stopped before page completion');
assert.match(activity, /override fun onReceivedSslError\([\s\S]*?handler\?\.cancel\(\)/, 'TLS certificate errors must fail closed');

console.log('Map picker WebView security boundary regression: PASS');
