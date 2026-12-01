const fs = require('fs');
const assert = require('assert');

const source = fs.readFileSync(
  'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/MainActivity.kt',
  'utf8'
);
const policy = fs.readFileSync(
  'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/BackgroundReauthenticationPolicy.kt',
  'utf8'
);
const login = fs.readFileSync('app/src/main/assets/screens/login.html', 'utf8');
const key = 'KEY_AUTHENTICATED_SHELL_PENDING_RESTORE';
const keyDeclaration = `private const val ${key} = "authenticated_shell_pending_restore"`;
assert(source.includes(keyDeclaration), 'Encrypted restoration marker is declared');

const onCreateStart = source.indexOf('override fun onCreate(savedInstanceState: Bundle?)');
const onCreateEnd = source.indexOf('private data class StartupPreparation', onCreateStart);
assert(onCreateStart >= 0 && onCreateEnd > onCreateStart, 'onCreate block is present');
const onCreate = source.slice(onCreateStart, onCreateEnd);
assert(onCreate.indexOf('initEncryptedPrefs()') < onCreate.indexOf(`getBoolean(${key}, false)`),
  'Persisted shell state is read only after encrypted preferences are initialized');
assert(onCreate.includes('wasAuthenticatedShellAtRecreation = true') &&
  onCreate.includes('isActivityRecreation = true'),
  'Process recreation without Bundle restores authenticated-shell context');
assert(onCreate.includes('processRestartedWithAuthenticatedShell = true'),
  'A cold process restart is distinguished from ordinary Activity recreation');
assert(!onCreate.includes('.putBoolean(KEY_REQUIRE_LOGIN_ON_NEXT_LAUNCH, true)'),
  'Process death restores the authenticated shell instead of impersonating explicit close');
assert(source.includes('processRestartedWithAuthenticatedShell = processRestartedWithAuthenticatedShell'),
  'The cold process restart state reaches the startup reauthentication decision');

const onResumeStart = source.indexOf('override fun onResume()');
const onResumeEnd = source.indexOf('override fun onSaveInstanceState', onResumeStart);
assert(onResumeStart >= 0 && onResumeEnd > onResumeStart, 'onResume block is present');
const onResume = source.slice(onResumeStart, onResumeEnd);
assert(onResume.includes('BackgroundReauthenticationPolicy.shouldRequireReauthentication('),
  'Return-to-app reauthentication uses the monotonic background threshold');
assert(onResume.includes('if (backgroundDurationExceeded &&') &&
  onResume.includes('updateSecurityLockPending(true, requireBiometric = true)'),
  'A minute or more in the background requires the native biometric gate for an active session');
assert(!onResume.includes('requiresSecurityReauthentication()'),
  'Background biometric reauthentication cannot be silently skipped by optional Remember-Me settings');
assert(onResume.includes('!backgroundDurationExceeded && timeoutMinutes > 0'),
  'Long background returns stay on biometric reauthentication instead of being redirected to login by auto-logout');
assert(policy.includes('const val REQUIRED_BACKGROUND_DURATION_MS: Long = 60_000L'),
  'The background biometric threshold is exactly one minute');
const reauthHelperStart = source.indexOf('private fun hasRememberedBiometricCredentials()');
const reauthHelperEnd = source.indexOf('private fun requiresSecurityReauthentication()', reauthHelperStart);
assert(reauthHelperStart >= 0 && reauthHelperEnd > reauthHelperStart,
  'Remember-Me biometric availability is checked in one helper');
const reauthHelper = source.slice(reauthHelperStart, reauthHelperEnd);
assert(reauthHelper.includes('remember_me') && reauthHelper.includes('saved_token') &&
  reauthHelper.includes('saved_user_id') && reauthHelper.includes('saved_username'),
  'Only complete Remember-Me state enables biometric reauthentication');
const nativeGateStart = source.indexOf('private fun requestSecurityReauthentication(');
const nativeGateEnd = source.indexOf('private fun showSecurityPinFallback()', nativeGateStart);
assert(nativeGateStart >= 0 && nativeGateEnd > nativeGateStart,
  'Native reauthentication gate is present');
assert(source.slice(nativeGateStart, nativeGateEnd).includes('forceBiometric ||') &&
  source.slice(nativeGateStart, nativeGateEnd).includes('hasRememberedBiometricCredentials()'),
  'Background restoration forces biometric while other lock modes retain their configured gate');
assert(onResume.includes('forceSecurityLogout("security_auto_logout", allowRememberMeBiometric = true)'),
  'An expired active session returns through Remember-Me biometric login instead of password-only fallback');
assert(!source.includes('biometricCancellationExpected'),
  'A global cancellation flag cannot let an old prompt callback affect a new prompt');
assert((source.match(/if \(promptGeneration != biometricPromptGeneration\) return/g) || []).length >= 4,
  'Success, failure, error, and construction callbacks reject stale prompt generations');

const onDestroyStart = source.indexOf('override fun onDestroy()');
const onDestroyEnd = source.indexOf('// ============================================================', onDestroyStart);
assert(onDestroyStart >= 0 && onDestroyEnd > onDestroyStart, 'onDestroy block is present');
const onDestroy = source.slice(onDestroyStart, onDestroyEnd);
assert(onDestroy.includes('handler.removeCallbacksAndMessages(null)'),
  'Activity handler callbacks are removed during teardown');
assert(onDestroy.includes('biometricPrompt?.cancelAuthentication()') &&
  onDestroy.includes('securityFallbackDialog?.dismiss()'),
  'BiometricPrompt and fallback dialog are released during teardown');

const onStopStart = source.indexOf('override fun onStop()');
const onStopEnd = source.indexOf('override fun onDestroy()', onStopStart);
assert(onStopStart >= 0 && onStopEnd > onStopStart, 'onStop block is present');
const onStop = source.slice(onStopStart, onStopEnd);
assert(onStop.includes('if (shouldStartBackgroundClock)'),
  'Internal activity/configuration transitions do not rewrite durable app background state');
assert(onStop.includes('!currentAuthToken.isNullOrBlank() && currentUserId > 0L'),
  'Only a live authenticated user can preserve the shell');
assert(onStop.includes('!webPageOwnsAuthentication()'),
  'Login and lock screens are excluded from protected-shell restoration');
assert(onStop.includes(`putBoolean(${key}, activeAuthenticatedShell)`),
  'The encrypted shell marker is updated atomically with the background transition');
assert(onStop.includes('KEY_SECURITY_BACKGROUND_AT_ELAPSED_REALTIME'),
  'Monotonic background timing is saved with the shell state');

const webViewLoadStart = source.indexOf('private fun loadWebViewFromAssets()');
const webViewLoadEnd = source.indexOf('private fun showErrorPage()', webViewLoadStart);
assert(webViewLoadStart >= 0 && webViewLoadEnd > webViewLoadStart, 'WebView route loader is present');
assert(source.slice(webViewLoadStart, webViewLoadEnd).includes('!startupDatabaseReady'),
  'No login asset or Remember-Me prompt can run before boot/session validation completes');
assert(source.includes('startupExpectedAsset = initialEntryAsset()') &&
  source.includes('loadWebViewFromAssets()'),
  'The validated startup route is loaded only after the DB/session preparation completes');

const exitStart = source.indexOf('fun exitApplication(): String');
const exitEnd = source.indexOf('fun lockSession(', exitStart);
assert(exitStart >= 0 && exitEnd > exitStart, 'Explicit close bridge handler is present');
const exit = source.slice(exitStart, exitEnd);
assert(exit.includes('explicitCloseRequested = true') &&
  exit.includes('putBoolean(KEY_REQUIRE_LOGIN_ON_NEXT_LAUNCH, true)') &&
  exit.includes('putBoolean(KEY_AUTHENTICATED_SHELL_PENDING_RESTORE, false)') &&
  exit.includes('.commit()'),
  'Explicit close durably saves its dedicated login route before finishing and cannot be mistaken for background restoration');
assert(!exit.includes('remove("remember_me")'),
  'Explicit close preserves Remember-Me so biometric login is optional on login.html');
const initialEntryStart = source.indexOf('private fun initialEntryAsset()');
const initialEntryEnd = source.indexOf('private fun updateStartupRouteAfterPageFinished', initialEntryStart);
assert(initialEntryStart >= 0 && initialEntryEnd > initialEntryStart &&
  source.slice(initialEntryStart, initialEntryEnd).includes('KEY_REQUIRE_LOGIN_ON_NEXT_LAUNCH, false)) return "login.html"'),
  'The explicit-close marker routes the next launch to login.html');
const savedCredentialsStart = source.indexOf('fun hasSavedCredentials(): String');
const savedCredentialsEnd = source.indexOf('// ============================================================', savedCredentialsStart);
assert(savedCredentialsStart >= 0 && savedCredentialsEnd > savedCredentialsStart &&
  source.slice(savedCredentialsStart, savedCredentialsEnd).includes('remember && hasToken && userId != 0L'),
  'Native Remember-Me availability requires both the opt-in and saved authentication data');
const biometricLoginStart = login.indexOf('async function triggerBiometricLogin()');
const biometricLoginEnd = login.indexOf('// Callback from Kotlin', biometricLoginStart);
assert(biometricLoginStart >= 0 && biometricLoginEnd > biometricLoginStart &&
  login.slice(biometricLoginStart, biometricLoginEnd).includes("apiCall('has_saved_credentials')") &&
  login.slice(biometricLoginStart, biometricLoginEnd).includes('credsResult.hasCredentials'),
  'login.html opens its biometric auto-login flow only when Remember-Me credentials exist');

const bootState = fs.readFileSync(
  'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/SessionBootState.kt',
  'utf8'
);
const bootReceiver = fs.readFileSync(
  'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/receiver/BootReceiver.kt',
  'utf8'
);
assert(bootState.includes('rebootCleanupPending') && bootState.includes('previousBootCount != currentBootCount') &&
  bootState.includes('currentElapsedRealtime < previousElapsedRealtime'),
  'Reboot detection supports trusted pending marker, BOOT_COUNT, and monotonic-clock fallback');
assert(bootReceiver.includes('recordBootForSessionCleanup(context.applicationContext)') &&
  bootReceiver.includes('KEY_REBOOT_CLEANUP_PENDING'),
  'Android boot broadcasts persist a cleanup marker before app startup routing');
assert(source.includes('.remove("remember_me")') &&
  source.includes('.remove(KEY_SECURITY_BACKGROUND_AT_ELAPSED_REALTIME)') &&
  source.includes('.putBoolean(KEY_SECURITY_BIOMETRIC_REAUTH_REQUIRED, false)'),
  'A detected reboot removes saved authentication and all pending native lock state');

const clearSessionStart = source.indexOf('private fun clearSessionState()');
const clearSessionEnd = source.indexOf('// ✅ دوال مساعدة داخل النشاط (safeEvaluateJs)', clearSessionStart);
assert(clearSessionStart >= 0 && clearSessionEnd > clearSessionStart, 'Session clear block is present');
assert(source.slice(clearSessionStart, clearSessionEnd).includes(`putBoolean(${key}, false)`),
  'Invalid sessions cannot restore the protected shell');
const bootCleanupStart = source.indexOf('private fun clearSessionAfterDeviceRebootIfNeeded');
const bootCleanupEnd = source.indexOf('/**\n     * All application screens', bootCleanupStart);
assert(bootCleanupStart >= 0 && bootCleanupEnd > bootCleanupStart, 'Device boot cleanup block is present');
const bootCleanup = source.slice(bootCleanupStart, bootCleanupEnd);
assert(bootCleanup.includes('.remove(KEY_REQUIRE_LOGIN_ON_NEXT_LAUNCH)') &&
  bootCleanup.includes('.putBoolean(' + key + ', false)'),
  'Device reboot reset clears protected-shell restoration state');

console.log('Session restore regression PASS: background return uses biometric-only shell restoration, explicit close uses login with optional Remember-Me, reboot clears credentials, and startup does not race login against session validation.');
