const fs = require('fs');
const assert = require('assert');

const activity = fs.readFileSync('app/src/main/assets/screens/activity-log.html', 'utf8');
const tasks = fs.readFileSync('app/src/main/assets/screens/tasks.html', 'utf8');
const audit = fs.readFileSync('app/src/main/assets/screens/audit-logs.html', 'utf8');

// activity-log uses an action dispatcher: the action name is resolved through
// a switch, then the bridge receives a serialized request object.
assert.match(
  activity,
  /function invokeExistingBridgeAction\(action, params = \{\}\)\s*\{[\s\S]*?switch \(action\)/,
  'activity-log must route bridge actions through its dispatcher'
);
assert.match(
  activity,
  /case ['"]getActivityLogs['"]:\s*[\s\S]*?result = bridge\.getActivityLogs\(JSON\.stringify\(\{/,
  'activity-log must map getActivityLogs to a serialized JSON request'
);
assert.match(
  activity,
  /invokeExistingBridgeAction\(action, params\)/,
  'activity-log API calls must pass through the action dispatcher'
);
assert.doesNotMatch(
  activity,
  /getActivityLogs\(Number\(/,
  'activity-log must never pass a numeric argument to getActivityLogs'
);

// tasks resolves the public action to a bridge method name, then invokes that
// method dynamically with the bridge as its receiver and the prepared args.
assert.match(
  tasks,
  /case ['"]getAuditLogs['"]:\s*method = ['"]getActivityLogs['"];\s*args = \[JSON\.stringify\(\{\s*limit:/,
  'tasks must map getAuditLogs to getActivityLogs with JSON parameters'
);
assert.match(
  tasks,
  /typeof bridge\[method\] !== ['"]function['"][\s\S]*?bridge\[method\]\.apply\(bridge, args\)/,
  'tasks must validate and dynamically invoke the resolved bridge method'
);
assert.doesNotMatch(
  tasks,
  /getActivityLogs\(Number\(/,
  'tasks must never pass a numeric argument to getActivityLogs'
);

// audit-logs uses a configurable method name and a shared dynamic invoke helper.
assert.match(
  audit,
  /listMethod:\s*['"]getActivityLogs['"]/,
  'audit-logs must configure getActivityLogs as its list method'
);
assert.match(
  audit,
  /const invoke\s*=\s*\(method,args=\[\]\)\s*=>\s*\{[\s\S]*?bridge\[method\]\.apply\(bridge,args\)/,
  'audit-logs must invoke the configured bridge method dynamically'
);
assert.match(
  audit,
  /invoke\(CFG\.listMethod,\[JSON\.stringify\(\{limit:CFG\.listLimit,offset:0\}\)\]\)/,
  'audit-logs must send getActivityLogs JSON parameters through the dynamic helper'
);

console.log('activity bridge contract regression: PASS');
