# ============================================================================
# Build Android APK — Production CI/CD Workflow
# ============================================================================
# Project: station-Abo_Ahmed2
# Target development branch: feature/ai-health-sqlite
#
# ANDROID ENVIRONMENT
# ----------------------------------------------------------------------------
# - Explicit Android SDK installation in validation and release jobs.
# - Java 17 (Temurin).
# - Android Platform 35.
# - Android Build Tools 35.0.0.
# - Android Platform Tools.
# - Explicit SDK / adb / sdkmanager / apksigner verification.
#
# BRANCH POLICY
# ----------------------------------------------------------------------------
# feature/ai-health-sqlite:
#   Validation + Signed Release APK
#
# All other branches and pull-request refs:
#   No validation job and no release job.
#
# workflow_dispatch:
#   The workflow may be dispatched manually from the UI, but both jobs
#   independently enforce feature/ai-health-sqlite before doing any work.
#
# SECURITY
# ----------------------------------------------------------------------------
# - GITHUB_TOKEN is read-only.
# - Release secrets are available ONLY to the release job.
# - Non-target refs cannot execute validation or release jobs.
# - Keystore stored outside repository workspace.
# - Keystore never uploaded as artifact.
# - Keystore cleanup runs even after failures.
# - No commits, branches, tags, or GitHub Releases are created.
#
# VALIDATION
# ----------------------------------------------------------------------------
# - Java 17.
# - Android SDK installation and verification.
# - Gradle wrapper verification.
# - Existing screen smoke tests.
# - Existing JavaScript regression tests.
# - Existing DOM / bridge / SQLite contract tests.
# - Chromium responsive viewport acceptance.
# - Kotlin / Robolectric tests.
# - Debug APK compilation.
#
# RELEASE
# ----------------------------------------------------------------------------
# - Requires successful validation.
# - Requires all signing secrets.
# - Requires exactly one final Release APK.
# - Verifies APK cryptographic signature.
# - Generates SHA256 for the final named APK.
# - Uploads only APK + SHA256SUMS.txt.
#
# EFFICIENCY
# ----------------------------------------------------------------------------
# - Gradle dependency cache.
# - Gradle build cache.
# - FIFO concurrency queue.
# - No cancellation of older active builds.
# - No Debug APK artifact upload.
#
# FINAL ARTIFACT
# ----------------------------------------------------------------------------
# Station_Abo_Ahmed_Release
#
#   Station_Abo_Ahmed_Release.apk
#   SHA256SUMS.txt
#
# ============================================================================

name: Build Android APK


# ============================================================================
# WORKFLOW TRIGGERS
# ============================================================================

on:

  push:
    branches:
      - feature/ai-health-sqlite

  workflow_dispatch:


# ============================================================================
# NATIVE FIFO BUILD QUEUE
# ============================================================================

concurrency:
  group: android-${{ github.workflow }}-${{ github.ref }}
  queue: max


# ============================================================================
# GITHUB TOKEN PERMISSIONS
# ============================================================================

permissions:
  contents: read


# ============================================================================
# GLOBAL GRADLE OPTIONS
# ============================================================================

env:
  GRADLE_OPTS: >-
    -Dorg.gradle.daemon=false
    -Dorg.gradle.parallel=true
    -Dorg.gradle.caching=true

  ANDROID_API_LEVEL: '35'
  ANDROID_BUILD_TOOLS_VERSION: '35.0.0'


# ============================================================================
# JOB 1 — VALIDATION
# ============================================================================

jobs:

  validate:

    name: Validate Android Project

    # Defense in depth: manual dispatches from other refs are no-ops.
    if: github.ref == 'refs/heads/feature/ai-health-sqlite'

    runs-on: ubuntu-latest

    timeout-minutes: 45

    steps:

      # ----------------------------------------------------------------------
      # Checkout exact revision
      # ----------------------------------------------------------------------

      - name: Checkout Project
        uses: actions/checkout@v7.0.1
        with:
          persist-credentials: false


      # ----------------------------------------------------------------------
      # Record exact tested revision
      # ----------------------------------------------------------------------

      - name: Record validation revision
        run: |
          set -euo pipefail

          echo "===== VALIDATION REVISION ====="

          echo "Repository: $GITHUB_REPOSITORY"
          echo "Ref: $GITHUB_REF"
          echo "SHA: $GITHUB_SHA"

          git rev-parse HEAD

          if [ "$(git rev-parse HEAD)" != "$GITHUB_SHA" ]; then
            echo "::error::Checked-out revision does not match GITHUB_SHA."
            exit 1
          fi

          {
            echo "## Validation revision"
            echo "- Repository: $GITHUB_REPOSITORY"
            echo "- Ref: $GITHUB_REF"
            echo "- SHA: $GITHUB_SHA"
          } >> "$GITHUB_STEP_SUMMARY"


      # ----------------------------------------------------------------------
      # Java 17 + Gradle dependency cache
      # ----------------------------------------------------------------------

      - name: Set up Java 17
        uses: actions/setup-java@v6.3.0
        with:
          distribution: temurin
          java-version: '17'
          cache: gradle


      # ----------------------------------------------------------------------
      # Verify Java
      # ----------------------------------------------------------------------

      - name: Verify Java version
        run: |
          set -euo pipefail

          java -version

          if ! java -version 2>&1 | grep -q '17\.'; then
            echo "::error::JDK 17 is required."
            exit 1
          fi


      # ----------------------------------------------------------------------
      # Explicit Android SDK installation
      # ----------------------------------------------------------------------

      - name: Set up Android SDK
        uses: android-actions/setup-android@v4


      # ----------------------------------------------------------------------
      # Install exact Android SDK packages
      # ----------------------------------------------------------------------

      - name: Install Android Platform and Build Tools
        run: |
          set -euo pipefail

          sdkmanager --install \
            "platforms;android-${ANDROID_API_LEVEL}" \
            "build-tools;${ANDROID_BUILD_TOOLS_VERSION}" \
            "platform-tools"

          echo "Android SDK packages installed."


      # ----------------------------------------------------------------------
      # Verify Android SDK installation
      # ----------------------------------------------------------------------

      - name: Verify Android SDK environment
        run: |
          set -euo pipefail

          SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"

          if [ -z "$SDK_ROOT" ]; then
            echo "::error::ANDROID_HOME and ANDROID_SDK_ROOT are both missing."
            exit 1
          fi

          if [ ! -d "$SDK_ROOT" ]; then
            echo "::error::Android SDK directory does not exist."
            exit 1
          fi

          echo "ANDROID_HOME=$SDK_ROOT"
          echo "ANDROID_SDK_ROOT=${ANDROID_SDK_ROOT:-not-set}"

          echo
          echo "===== SDK MANAGER ====="

          sdkmanager --version

          echo
          echo "===== ADB ====="

          adb version

          echo
          echo "===== INSTALLED SDK PACKAGES ====="

          sdkmanager --list_installed

          echo
          echo "===== REQUIRED SDK COMPONENTS ====="

          test -d "$SDK_ROOT/platforms/android-${ANDROID_API_LEVEL}"

          test -d "$SDK_ROOT/build-tools/${ANDROID_BUILD_TOOLS_VERSION}"

          test -x "$SDK_ROOT/build-tools/${ANDROID_BUILD_TOOLS_VERSION}/apksigner"

          echo "Android Platform verified."
          echo "Android Build Tools verified."
          echo "apksigner verified."

          echo
          echo "===== ANDROID SDK ENVIRONMENT READY ====="


      # ----------------------------------------------------------------------
      # Verify Gradle wrapper
      # ----------------------------------------------------------------------

      - name: Verify Gradle wrapper
        run: |
          set -euo pipefail

          if [ ! -f "./gradlew" ]; then
            echo "::error::gradlew was not found in repository root."
            exit 1
          fi

          if [ ! -f "./gradle/wrapper/gradle-wrapper.properties" ]; then
            echo "::error::Gradle wrapper configuration was not found."
            exit 1
          fi

          chmod +x ./gradlew

          echo "===== GRADLE VERSION ====="

          ./gradlew --version --no-daemon

          echo "Gradle wrapper verified."


      # ----------------------------------------------------------------------
      # Verify smoke-test script
      # ----------------------------------------------------------------------

      - name: Verify screen smoke test
        run: |
          set -euo pipefail

          if [ ! -f "./screen-smoke-test.py" ]; then
            echo "::error::screen-smoke-test.py was not found."
            exit 1
          fi

          python3 --version
          node --version

          echo "Smoke-test script verified."


      # ----------------------------------------------------------------------
      # Existing screen and business regression tests
      # ----------------------------------------------------------------------

      - name: Run notification and SMS screens smoke tests
        run: |
          set -euo pipefail

          python3 ./screen-smoke-test.py

          node ./employee-management-ui-regression-test.js

          node ./customer-debts-modal-bridge-regression-test.js

          node ./customer-debt-centralization-regression-test.js

          node ./stage4-debt-unification-regression-test.js

          node ./dashboard-reminder-throttle-test.js

          node ./operational-constrained-forms-regression-test.js

          node ./maintenance-schedule-data-contract-test.js


      # ----------------------------------------------------------------------
      # Activity bridge contract
      # ----------------------------------------------------------------------

      - name: Run activity bridge contract regression
        run: |
          set -euo pipefail

          test -f ./activity-bridge-contract-regression-test.js

          node ./activity-bridge-contract-regression-test.js


      # ----------------------------------------------------------------------
      # Chromium setup
      # ----------------------------------------------------------------------

      - name: Set up Chromium for responsive viewport acceptance
        id: setup-chrome
        uses: browser-actions/setup-chrome@v2.1.2
        with:
          chrome-version: stable


      # ----------------------------------------------------------------------
      # Responsive viewport acceptance
      # ----------------------------------------------------------------------

      - name: Run responsive viewport acceptance
        env:
          CHROME_BIN: ${{ steps.setup-chrome.outputs.chrome-path }}
        run: |
          set -euo pipefail

          test -x "$CHROME_BIN"

          "$CHROME_BIN" --version

          python3 ./responsive-viewport-acceptance.py


      # ----------------------------------------------------------------------
      # Business-day, trips, fleet, and SQLite tests
      # ----------------------------------------------------------------------

      - name: Verify local business-day boundary
        run: |
          set -euo pipefail

          node ./app/src/test/js/business-day.test.js

          node ./trips-workspace-bridge-regression-test.js

          node ./vehicle-tracking-map-bridge-regression-test.js

          node ./delivery-map-regression-test.js

          python3 ./sqlite-query-plan-regression-test.py

          python3 ./fuel_sales_performance_test.py

          # Inventory-movement regressions (the employee UI test runs after npm ci below).
          node ./inventory-movements-unified-regression-test.js

          python3 ./inventory-movements-fuel-sqlite-regression-test.py


      # ----------------------------------------------------------------------
      # Reports and Fuel Readings contracts
      # ----------------------------------------------------------------------

      - name: Verify reports and Fuel Readings contracts
        run: |
          set -euo pipefail

          node ./reports-module-contract-test.js

          node ./reports-unbounded-query-test.js

          node ./reports-backend-capability-test.js

          node ./reports-production-verification.js


      # ----------------------------------------------------------------------
      # POS and fuel stock-event contract
      # ----------------------------------------------------------------------

      - name: Verify canonical POS and fuel stock-event contract
        run: |
          set -euo pipefail

          node ./sales-stock-event-contract-regression-test.js

          node ./product-stock-pos-regression-test.js


      # ----------------------------------------------------------------------
      # Node.js 22 for Cloud Run tests
      # ----------------------------------------------------------------------

      - name: Set up Node.js 22
        uses: actions/setup-node@v7.1.0
        with:
          node-version: '22'
          cache: npm
          cache-dependency-path: package-lock.json


      # ----------------------------------------------------------------------
      # Install root JavaScript regression dependencies
      # ----------------------------------------------------------------------

      - name: Install root JavaScript regression dependencies
        run: |
          set -euo pipefail

          if [ ! -f package-lock.json ]; then
            echo "::error::Root package-lock.json was not found."
            exit 1
          fi

          npm ci --ignore-scripts --no-audit --no-fund

          node ./employee-payments-sqlite-integration-test.js


      # ----------------------------------------------------------------------
      # Navigation and offline banner
      # ----------------------------------------------------------------------

      - name: Run navigation and offline-banner DOM regression
        run: |
          set -euo pipefail

          node ./navigation-offline-regression-test.js


      # ----------------------------------------------------------------------
      # Map picker WebView security boundary
      # ----------------------------------------------------------------------

      - name: Verify map picker WebView security boundary
        run: |
          set -euo pipefail
          node ./map-picker-webview-security-regression-test.js


      # ----------------------------------------------------------------------
      # Authentication and SQLite session-principal regression
      # ----------------------------------------------------------------------

      - name: Verify authentication and SQLite session-principal security
        run: |
          set -euo pipefail
          node ./authentication-session-bridge-security-regression-test.js
          ./gradlew :app:testDebugUnitTest --tests 'com.aistudio.dieselstationsms.kxmpzq.DatabaseHelperSessionSecurityTest' --no-daemon


      # ----------------------------------------------------------------------
      # Fleet and delivery integration
      # ----------------------------------------------------------------------

      - name: Verify fleet and delivery integration
        run: |
          set -euo pipefail

          node ./vehicle-expenses-workspace-bridge-regression-test.js

          node ./vehicles-android-bridge-unit-test.js

          node ./fleet-delivery-trip-expense-integration.test.js


      # ----------------------------------------------------------------------
      # Cloud Run routing service tests
      # ----------------------------------------------------------------------

      - name: Run Cloud Run routing service tests
        working-directory: cloud-run/station-routes
        run: |
          set -euo pipefail

          npm install --no-audit --no-fund

          npm test


      # ----------------------------------------------------------------------
      # Kotlin / Robolectric / Debug APK
      # ----------------------------------------------------------------------

      - name: Run Kotlin and Robolectric tests and compile Debug APK
        run: |
          set -euo pipefail

          ./gradlew \
            :app:securityCheck \
            testDebugUnitTest \
            assembleDebug \
            --no-daemon \
            --stacktrace


      # ----------------------------------------------------------------------
      # Verify Debug APK exists
      # ----------------------------------------------------------------------

      - name: Verify Debug APK build output
        run: |
          set -euo pipefail

          DEBUG_APK="app/build/outputs/apk/debug/app-debug.apk"

          if [ ! -s "$DEBUG_APK" ]; then
            echo "::error::Expected Debug APK was not produced."
            exit 1
          fi

          ls -lh "$DEBUG_APK"

          echo "Debug APK compilation verified."

          {
            echo
            echo "## Validation result"
            echo "- Android SDK: installed and verified"
            echo "- Gradle tests: passed"
            echo "- Debug APK: produced"
          } >> "$GITHUB_STEP_SUMMARY"


# ============================================================================
# JOB 2 — SIGNED PRODUCTION RELEASE
# ============================================================================

  release:

    name: Build Signed Release APK

    needs:
      - validate

    # Release secrets are reachable only from the sole authorized branch.
    if: github.ref == 'refs/heads/feature/ai-health-sqlite'

    runs-on: ubuntu-latest

    timeout-minutes: 45

    steps:


      # ----------------------------------------------------------------------
      # Checkout exact revision being released
      # ----------------------------------------------------------------------

      - name: Checkout Project
        uses: actions/checkout@v7.0.1
        with:
          persist-credentials: false


      # ----------------------------------------------------------------------
      # Verify exact SHA
      # ----------------------------------------------------------------------

      - name: Verify release revision
        run: |
          set -euo pipefail

          ACTUAL_SHA="$(git rev-parse HEAD)"

          echo "Expected SHA: $GITHUB_SHA"
          echo "Actual SHA:   $ACTUAL_SHA"

          if [ "$ACTUAL_SHA" != "$GITHUB_SHA" ]; then
            echo "::error::Release checkout does not match validated revision."
            exit 1
          fi


      # ----------------------------------------------------------------------
      # Java 17
      # ----------------------------------------------------------------------

      - name: Set up Java 17
        uses: actions/setup-java@v6.3.0
        with:
          distribution: temurin
          java-version: '17'
          cache: gradle


      # ----------------------------------------------------------------------
      # Explicit Android SDK setup
      # ----------------------------------------------------------------------

      - name: Set up Android SDK
        uses: android-actions/setup-android@v4


      # ----------------------------------------------------------------------
      # Install Android SDK packages
      # ----------------------------------------------------------------------

      - name: Install Android Platform and Build Tools
        run: |
          set -euo pipefail

          sdkmanager --install \
            "platforms;android-${ANDROID_API_LEVEL}" \
            "build-tools;${ANDROID_BUILD_TOOLS_VERSION}" \
            "platform-tools"


      # ----------------------------------------------------------------------
      # Verify release SDK
      # ----------------------------------------------------------------------

      - name: Verify release Android SDK
        run: |
          set -euo pipefail

          SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"

          if [ -z "$SDK_ROOT" ]; then
            echo "::error::Android SDK path is missing."
            exit 1
          fi

          test -d "$SDK_ROOT/platforms/android-${ANDROID_API_LEVEL}"

          test -d "$SDK_ROOT/build-tools/${ANDROID_BUILD_TOOLS_VERSION}"

          test -x "$SDK_ROOT/build-tools/${ANDROID_BUILD_TOOLS_VERSION}/apksigner"

          sdkmanager --version

          adb version

          echo "Release Android SDK verified."


      # ----------------------------------------------------------------------
      # Gradle wrapper
      # ----------------------------------------------------------------------

      - name: Verify Gradle wrapper
        run: |
          set -euo pipefail

          if [ ! -f "./gradlew" ]; then
            echo "::error::gradlew was not found."
            exit 1
          fi

          if [ ! -f "./gradle/wrapper/gradle-wrapper.properties" ]; then
            echo "::error::Gradle wrapper configuration was not found."
            exit 1
          fi

          chmod +x ./gradlew

          ./gradlew --version --no-daemon


      # ======================================================================
      # RELEASE SIGNING SECRETS
      # ======================================================================

      - name: Verify signing secrets exist
        env:
          RELEASE_KEYSTORE_BASE64: ${{ secrets.RELEASE_KEYSTORE_BASE64 }}
          RELEASE_KEYSTORE_PASSWORD: ${{ secrets.RELEASE_KEYSTORE_PASSWORD }}
          RELEASE_KEY_ALIAS: ${{ secrets.RELEASE_KEY_ALIAS }}
          RELEASE_KEY_PASSWORD: ${{ secrets.RELEASE_KEY_PASSWORD }}

        run: |
          set -euo pipefail

          missing=0

          if [ -z "$RELEASE_KEYSTORE_BASE64" ]; then
            echo "::error::Missing secret: RELEASE_KEYSTORE_BASE64"
            missing=1
          fi

          if [ -z "$RELEASE_KEYSTORE_PASSWORD" ]; then
            echo "::error::Missing secret: RELEASE_KEYSTORE_PASSWORD"
            missing=1
          fi

          if [ -z "$RELEASE_KEY_ALIAS" ]; then
            echo "::error::Missing secret: RELEASE_KEY_ALIAS"
            missing=1
          fi

          if [ -z "$RELEASE_KEY_PASSWORD" ]; then
            echo "::error::Missing secret: RELEASE_KEY_PASSWORD"
            missing=1
          fi

          if [ "$missing" -ne 0 ]; then
            echo "::error::One or more Release signing secrets are missing."
            exit 1
          fi

          echo "All required signing secrets are present."


      # ======================================================================
      # DECODE RELEASE KEYSTORE
      # ======================================================================

      - name: Decode Release Keystore
        env:
          RELEASE_KEYSTORE_BASE64: ${{ secrets.RELEASE_KEYSTORE_BASE64 }}

        run: |
          set -euo pipefail

          umask 077

          KEYSTORE="$RUNNER_TEMP/station-release.keystore"

          printf '%s' "$RELEASE_KEYSTORE_BASE64" \
            | base64 --decode > "$KEYSTORE"

          if [ ! -s "$KEYSTORE" ]; then
            echo "::error::Decoded keystore is empty."
            exit 1
          fi

          chmod 600 "$KEYSTORE"

          echo "Release keystore decoded successfully."


      # ======================================================================
      # VERIFY KEYSTORE AND ALIAS
      # ======================================================================

      - name: Verify Release Keystore and Alias
        env:
          RELEASE_KEYSTORE_PASSWORD: ${{ secrets.RELEASE_KEYSTORE_PASSWORD }}
          RELEASE_KEY_ALIAS: ${{ secrets.RELEASE_KEY_ALIAS }}

        run: |
          set -euo pipefail

          KEYSTORE="$RUNNER_TEMP/station-release.keystore"

          if [ ! -s "$KEYSTORE" ]; then
            echo "::error::Release keystore is missing."
            exit 1
          fi

          keytool -list \
            -keystore "$KEYSTORE" \
            -storepass "$RELEASE_KEYSTORE_PASSWORD" \
            -alias "$RELEASE_KEY_ALIAS" \
            > /dev/null

          echo "Release keystore and alias verified."


      # ======================================================================
      # SIGNED RELEASE BUILD
      # ======================================================================

      - name: Clean and Build Signed Release APK
        env:
          RELEASE_KEYSTORE_PATH: ${{ runner.temp }}/station-release.keystore
          RELEASE_KEYSTORE_PASSWORD: ${{ secrets.RELEASE_KEYSTORE_PASSWORD }}
          RELEASE_KEY_ALIAS: ${{ secrets.RELEASE_KEY_ALIAS }}
          RELEASE_KEY_PASSWORD: ${{ secrets.RELEASE_KEY_PASSWORD }}

        run: |
          set -euo pipefail

          ./gradlew assembleRelease \
            --no-daemon \
            --stacktrace


      # ======================================================================
      # LOCATE FINAL RELEASE APK
      # ======================================================================

      - name: Locate Release APK
        id: apk

        run: |
          set -euo pipefail

          OUTPUT_DIR="app/build/outputs/apk"

          if [ ! -d "$OUTPUT_DIR" ]; then
            echo "::error::Release APK output directory was not found."
            exit 1
          fi

          mapfile -t APKS < <(
            find "$OUTPUT_DIR" \
              -type f \
              -name "*.apk" \
              ! -name "*-unsigned.apk" \
              ! -name "*-unaligned.apk" \
              | sort
          )

          if [ "${#APKS[@]}" -eq 0 ]; then
            echo "::error::No signed Release APK was produced."
            exit 1
          fi

          if [ "${#APKS[@]}" -ne 1 ]; then
            echo "::error::Expected exactly one final Release APK."

            printf '%s\n' "${APKS[@]}"

            exit 1
          fi

          APK="${APKS[0]}"

          if [ ! -s "$APK" ]; then
            echo "::error::Release APK is empty."
            exit 1
          fi

          echo "APK=$APK" >> "$GITHUB_OUTPUT"

          echo "Release APK located: $APK"


      # ======================================================================
      # VERIFY APK SIGNATURE
      # ======================================================================

      - name: Verify APK Signature
        env:
          APK: ${{ steps.apk.outputs.APK }}

        run: |
          set -euo pipefail

          SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"

          if [ -z "$SDK_ROOT" ]; then
            echo "::error::Android SDK path is missing."
            exit 1
          fi

          APKSIGNER="$SDK_ROOT/build-tools/${ANDROID_BUILD_TOOLS_VERSION}/apksigner"

          if [ ! -x "$APKSIGNER" ]; then
            echo "::error::Expected apksigner was not found."
            exit 1
          fi

          if [ ! -s "$APK" ]; then
            echo "::error::APK is missing or empty."
            exit 1
          fi

          echo "===== APK SIGNATURE VERIFICATION ====="

          "$APKSIGNER" verify \
            --verbose \
            --print-certs \
            "$APK"


      # ======================================================================
      # PREPARE FINAL ARTIFACT
      # ======================================================================

      - name: Prepare Final Release Artifact
        env:
          APK: ${{ steps.apk.outputs.APK }}

        run: |
          set -euo pipefail

          rm -rf release-artifact

          mkdir -p release-artifact

          FINAL_APK="release-artifact/Station_Abo_Ahmed_Release.apk"

          cp "$APK" "$FINAL_APK"

          if [ ! -s "$FINAL_APK" ]; then
            echo "::error::Final APK is missing or empty."
            exit 1
          fi

          echo "Final APK prepared."

          ls -lh "$FINAL_APK"


      # ======================================================================
      # GENERATE SHA256 FOR FINAL APK NAME
      # ======================================================================

      - name: Generate SHA256 Checksum
        run: |
          set -euo pipefail

          FINAL_APK="release-artifact/Station_Abo_Ahmed_Release.apk"

          CHECKSUM_FILE="release-artifact/SHA256SUMS.txt"

          if [ ! -s "$FINAL_APK" ]; then
            echo "::error::Final APK is missing."
            exit 1
          fi

          (
            cd release-artifact

            sha256sum Station_Abo_Ahmed_Release.apk \
              > SHA256SUMS.txt
          )

          if [ ! -s "$CHECKSUM_FILE" ]; then
            echo "::error::SHA256SUMS.txt was not generated."
            exit 1
          fi

          echo "===== FINAL APK SHA256 ====="

          cat "$CHECKSUM_FILE"

          echo
          echo "===== FINAL ARTIFACT ====="

          ls -lah release-artifact


      # ======================================================================
      # VERIFY FINAL ARTIFACT CHECKSUM
      # ======================================================================

      - name: Verify Final Artifact Checksum
        run: |
          set -euo pipefail

          cd release-artifact

          sha256sum --check SHA256SUMS.txt

          echo "Final APK checksum verified."


      # ======================================================================
      # CLEAN SIGNING MATERIAL
      # ======================================================================

      - name: Clean Signing Material
        if: always()

        run: |
          KEYSTORE="$RUNNER_TEMP/station-release.keystore"

          if [ -f "$KEYSTORE" ]; then
            rm -f "$KEYSTORE"

            echo "Release keystore removed."
          else
            echo "Release keystore was already absent."
          fi


      # ======================================================================
      # UPLOAD FINAL RELEASE ARTIFACTS
      # ======================================================================

      - name: Upload Release APK
        uses: actions/upload-artifact@v7.0.2

        with:
          name: Station_Abo_Ahmed_Release

          path: |
            release-artifact/Station_Abo_Ahmed_Release.apk
            release-artifact/SHA256SUMS.txt

          if-no-files-found: error

          retention-days: 14


      # ======================================================================
      # RELEASE SUMMARY
      # ======================================================================

      - name: Write Release Summary
        if: success()

        run: |
          set -euo pipefail

          {
            echo "## Signed Release completed"
            echo
            echo "- Repository: $GITHUB_REPOSITORY"
            echo "- Ref: $GITHUB_REF"
            echo "- SHA: $GITHUB_SHA"
            echo "- Android API: $ANDROID_API_LEVEL"
            echo "- Build Tools: $ANDROID_BUILD_TOOLS_VERSION"
            echo "- APK signature: verified"
            echo "- SHA256: generated and verified"
            echo "- Keystore: cleaned from runner"
            echo "- Artifact: Station_Abo_Ahmed_Release"
          } >> "$GITHUB_STEP_SUMMARY"
