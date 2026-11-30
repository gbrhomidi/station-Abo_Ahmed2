/*
 * Shared navigation runtime for the local station WebView.
 * It normalizes all home/back controls without replacing page-specific business logic.
 */
(function () {
    'use strict';

    var EXIT_MS = 180;
    var HOME_RETURN_KEY = 'station-home-return-target';
    var OFFLINE_TEXT = /لا\s*يوجد\s*اتصال|offline|android\s*bridge|connection\s*lost/i;
    var navigating = false;
    var styleId = 'station-navigation-runtime-style';

    function installStyles() {
        if (document.getElementById(styleId)) return;
        var style = document.createElement('style');
        style.id = styleId;
        style.textContent = [
            'html:not(.station-page-ready):not(.station-page-exit) body {',
            '  opacity: 0;',
            '  transform: translate3d(-14px, 0, 0);',
            '}',
            'html.station-page-ready body {',
            '  opacity: 1;',
            '  transform: none;',
            '  transition: opacity 180ms ease, transform 180ms ease;',
            '}',
            'html.station-page-exit body {',
            '  opacity: 0;',
            '  transform: translate3d(14px, 0, 0);',
            '  transition: opacity 180ms ease, transform 180ms ease;',
            '  pointer-events: none;',
            '}',
            '@media (prefers-reduced-motion: reduce) {',
            '  html.station-page-ready body, html.station-page-exit body {',
            '    transition-duration: 1ms !important;',
            '  }',
            '}'
        ].join('\n');
        (document.head || document.documentElement).appendChild(style);
    }

    function markPageReady() {
        installStyles();
        document.documentElement.classList.add('station-page-ready');
    }

    function beginPageExit() {
        if (navigating) return false;
        navigating = true;
        installStyles();
        document.documentElement.classList.remove('station-page-ready');
        document.documentElement.classList.add('station-page-exit');
        return true;
    }

    function rememberHomeReturnTarget() {
        try {
            var pathname = String(window.location.pathname || '').replace(/\\/g, '/');
            var match = pathname.match(/(?:^|\/)screens\/([^/]+\.html)$/i);
            if (!match) return;
            window.localStorage.setItem(HOME_RETURN_KEY, JSON.stringify({
                path: 'screens/' + match[1],
                timestamp: Date.now()
            }));
        } catch (_) {}
    }

    function hideOfflineNotice(node) {
        if (!node || node.nodeType !== 1) return;
        var id = String(node.id || '').toLowerCase();
        var classes = String(node.className || '').toLowerCase();
        var text = String(node.textContent || '');
        if (/offline|connection-bar/.test(classes) ||
            /offline|offlinebanner|connectionbar/.test(id) || OFFLINE_TEXT.test(text)) {
            node.classList.remove('show', 'visible', 'active');
            node.setAttribute('hidden', 'hidden');
            node.style.setProperty('display', 'none', 'important');
            if (node.parentNode && /toast|alert|notice|banner|connection/.test(classes + ' ' + id)) {
                node.remove();
            }
        }
    }

    function suppressOfflineNotices() {
        var style = document.createElement('style');
        style.id = 'station-offline-notice-suppression';
        style.textContent = [
            '.offline-banner, .offline, .connection-bar, #offlineBanner, [data-offline-notice] {',
            '  display: none !important; visibility: hidden !important; opacity: 0 !important;',
            '  pointer-events: none !important;',
            '}'
        ].join('\n');
        (document.head || document.documentElement).appendChild(style);
        var scan = function (root) {
            if (!root || root.nodeType !== 1) return;
            hideOfflineNotice(root);
            if (root.querySelectorAll) root.querySelectorAll('.offline-banner, .offline, .connection-bar, #offlineBanner, [data-offline-notice], [role="alert"], .toast').forEach(hideOfflineNotice);
        };
        scan(document.documentElement);
        new MutationObserver(function (records) {
            records.forEach(function (record) {
                record.addedNodes.forEach(scan);
                if (record.target && record.target.nodeType === 1) hideOfflineNotice(record.target);
            });
        }).observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'style', 'hidden'] });
    }

    function isHomeControl(element) {
        if (!element || !element.getAttribute) return false;

        var id = (element.id || '').toLowerCase();
        var action = (element.getAttribute('data-action') ||
            element.getAttribute('data-sidebar-action') ||
            element.getAttribute('data-sidebar') || '').toLowerCase();
        var onclick = (element.getAttribute('onclick') || '').toLowerCase();
        var href = (element.getAttribute('href') || '').toLowerCase();
        var label = ((element.getAttribute('aria-label') || '') + ' ' +
            (element.getAttribute('title') || '')).toLowerCase();

        if (action === 'home' || action === 'back') return true;
        if (/^(home(btn|button)?|btnback|sidebarback)$/.test(id)) return true;
        if (onclick.indexOf('gohome(') !== -1 ||
            onclick.indexOf("handlesidebaraction('home')") !== -1 ||
            onclick.indexOf('handlebuttonclick(\'home\')') !== -1 ||
            onclick.indexOf('handlebuttonclick(\'back\')') !== -1 ||
            onclick.indexOf("location.href='../main.html'") !== -1 ||
            onclick.indexOf("location.replace('../main.html'") !== -1 ||
            onclick.indexOf("location.href='file:///android_asset/main.html'") !== -1 ||
            /(^|\/)main\.html(?:[?#]|$)/.test(href)) {
            return true;
        }

        // Limit text-based fallback to clearly identified navigation controls.
        var isButton = element.tagName === 'BUTTON' || element.getAttribute('role') === 'button';
        return isButton && /(^|\s)(رجوع|الرئيسية|الصفحة الرئيسية)(\s|$)/.test(label);
    }

    function navigateHome(event) {
        if (event) {
            event.preventDefault();
            event.stopImmediatePropagation();
        }
        rememberHomeReturnTarget();
        if (!beginPageExit()) return false;
        var destination = new URL('../main.html', window.location.href).href;
        window.setTimeout(function () {
            window.location.replace(destination);
        }, EXIT_MS);
        return false;
    }

    // Capture phase runs before inline handlers and ordinary addEventListener handlers.
    // This gives every page one stable, deduplicated home/back behavior.
    document.addEventListener('click', function (event) {
        var element = event.target && event.target.closest
            ? event.target.closest('button, a, [role="button"]')
            : null;
        if (element && isHomeControl(element)) navigateHome(event);
    }, true);

    window.__stationBeginPageExit = beginPageExit;
    window.__stationNavigateHome = navigateHome;
    window.__stationHomeReturnKey = HOME_RETURN_KEY;

    suppressOfflineNotices();

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', markPageReady, { once: true });
    } else {
        markPageReady();
    }
}());
