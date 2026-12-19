package com.supportlauncher.mobile.youtube

object YouTubeJsObserver {
    val OBSERVER_SCRIPT = """
        (function() {
          if (window.__slmYtObserverInstalled) return;
          window.__slmYtObserverInstalled = true;

          if (typeof window.__slmBackgroundPlaybackEnabled === 'undefined') {
            window.__slmBackgroundPlaybackEnabled = true;
          }

          var origHiddenDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'hidden');
          var origVisDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState');
          try {
            Object.defineProperty(document, 'hidden', {
              configurable: true,
              get: function() {
                if (window.__slmBackgroundPlaybackEnabled) return false;
                return origHiddenDesc && origHiddenDesc.get ? origHiddenDesc.get.call(document) : false;
              }
            });
            Object.defineProperty(document, 'visibilityState', {
              configurable: true,
              get: function() {
                if (window.__slmBackgroundPlaybackEnabled) return 'visible';
                return origVisDesc && origVisDesc.get ? origVisDesc.get.call(document) : 'visible';
              }
            });
          } catch (e) {}

          function blockVisibilityEvent(e) {
            if (window.__slmBackgroundPlaybackEnabled) {
              e.stopImmediatePropagation();
            }
          }
          ['visibilitychange', 'webkitvisibilitychange'].forEach(function(evt) {
            document.addEventListener(evt, blockVisibilityEvent, true);
            window.addEventListener(evt, blockVisibilityEvent, true);
          });
          document.addEventListener('pagehide', blockVisibilityEvent, true);
          window.addEventListener('pagehide', blockVisibilityEvent, true);

          function extractVideoId(url) {
            try {
              var u = new URL(url);
              var v = u.searchParams.get('v');
              if (v && /^[A-Za-z0-9_-]{11}$/.test(v)) return v;
              var parts = u.pathname.split('/').filter(Boolean);
              if (parts.length >= 2 && (parts[0] === 'shorts' || parts[0] === 'live' || parts[0] === 'embed')) {
                if (/^[A-Za-z0-9_-]{11}$/.test(parts[1])) return parts[1];
              }
            } catch (e) {}
            return '';
          }

          function readTitle() {
            var h2 = document.querySelector('h2.slim-video-information-title, .slim-video-metadata-header h2, h1.ytd-watch-metadata');
            var text = h2 ? (h2.textContent || '').trim() : '';
            if (text) return text;
            return (document.title || '').replace(/\s*-\s*YouTube\s*$/, '').trim();
          }

          var lastVideoId = '';
          function report(reason) {
            if (!window.YouTubeNativeBridge) return;
            var url = location.href;
            var vid = extractVideoId(url);
            var video = document.querySelector('video');
            var pos = video && isFinite(video.currentTime) ? video.currentTime : 0;
            var paused = video ? Boolean(video.paused) : true;
            var title = readTitle();
            if (vid && vid !== lastVideoId) {
              lastVideoId = vid;
              reason = 'navigate';
            }
            window.YouTubeNativeBridge.onPlayerState(vid, title, pos, paused, url, reason);
          }

          function applyPendingSeek() {
            var pending = window.__slmPendingSeek;
            if (!pending) return;
            var vid = extractVideoId(location.href);
            var video = document.querySelector('video');
            if (vid && vid === pending.videoId && video && video.readyState >= 1) {
              try {
                video.currentTime = pending.seconds;
                video.play().catch(function(){});
                window.__slmPendingSeek = null;
              } catch (e) {}
            }
          }

          function syncPortraitGuard() {
            var isPortrait = !window.__slmLandscapeMode;
            document.documentElement.classList.toggle('slm-portrait-guard', isPortrait);
            if (isPortrait && !document.getElementById('slm-portrait-guard-style')) {
              var st = document.createElement('style');
              st.id = 'slm-portrait-guard-style';
              st.textContent = 'html.slm-portrait-guard .fullscreen-icon, html.slm-portrait-guard .ytp-fullscreen-button, html.slm-portrait-guard button[aria-label*="全画面"], html.slm-portrait-guard button[aria-label*="Full screen"] { display: none !important; }';
              (document.head || document.documentElement).appendChild(st);
            }
            if (isPortrait && document.fullscreenElement && document.exitFullscreen) {
              try { document.exitFullscreen().catch(function(){}); } catch (e) {}
            }
          }

          function updateLandscapeVideoClass() {
            syncPortraitGuard();
            var video = document.querySelector('video');
            var active = Boolean(window.__slmLandscapeMode && extractVideoId(location.href) && video);
            document.documentElement.classList.toggle('slm-landscape-video', active);
            if (active && video) {
              var rect = video.getBoundingClientRect();
              if (rect.width < 50 || rect.height < 50) {
                document.documentElement.classList.remove('slm-landscape-video');
              }
            }
          }

          function hookVideo() {
            var video = document.querySelector('video');
            if (video && !video.__slmHooked) {
              video.__slmHooked = true;
              video.addEventListener('play', function() { report('play'); });
              video.addEventListener('playing', function() { report('play'); });
              video.addEventListener('pause', function() { report('pause'); });
              video.addEventListener('ended', function() { report('ended'); });
              video.addEventListener('loadedmetadata', applyPendingSeek);
            }
            applyPendingSeek();
            updateLandscapeVideoClass();
          }

          window.addEventListener('yt-navigate-finish', function() {
            hookVideo();
            report('navigate');
          });
          window.addEventListener('popstate', function() {
            hookVideo();
            report('navigate');
          });
          document.addEventListener('visibilitychange', function() {
            if (document.visibilityState === 'hidden') report('background');
          });
          document.addEventListener('fullscreenchange', syncPortraitGuard);

          setInterval(function() {
            hookVideo();
            report('poll');
          }, 2000);

          hookVideo();
          report('init');
        })();
    """.trimIndent()

    fun backgroundPlaybackScript(enabled: Boolean): String {
        return "window.__slmBackgroundPlaybackEnabled = $enabled;"
    }

    fun pauseScript(): String {
        return """
            (function() {
              var video = document.querySelector('video');
              if (video && !video.paused) {
                try { video.pause(); } catch (e) {}
              }
            })();
        """.trimIndent()
    }

    fun playScript(): String {
        return """
            (function() {
              var video = document.querySelector('video');
              if (video && video.paused) {
                try { video.play().catch(function(){}); } catch (e) {}
              }
            })();
        """.trimIndent()
    }

    fun seekScript(videoId: String, seconds: Double): String {
        val safeId = videoId.replace("'", "")
        return """
            (function() {
              window.__slmPendingSeek = { videoId: '$safeId', seconds: $seconds };
              var video = document.querySelector('video');
              if (video && video.readyState >= 1) {
                try {
                  video.currentTime = $seconds;
                  video.play().catch(function(){});
                  window.__slmPendingSeek = null;
                } catch (e) {}
              }
            })();
        """.trimIndent()
    }

    fun landscapeFitScript(enabled: Boolean): String {
        if (!enabled) {
            return """
                (function() {
                  window.__slmLandscapeMode = false;
                  document.documentElement.classList.remove('slm-landscape-video');
                  document.documentElement.classList.add('slm-portrait-guard');
                  if (!document.getElementById('slm-portrait-guard-style')) {
                    var st = document.createElement('style');
                    st.id = 'slm-portrait-guard-style';
                    st.textContent = 'html.slm-portrait-guard .fullscreen-icon, html.slm-portrait-guard .ytp-fullscreen-button, html.slm-portrait-guard button[aria-label*="全画面"], html.slm-portrait-guard button[aria-label*="Full screen"] { display: none !important; }';
                    (document.head || document.documentElement).appendChild(st);
                  }
                  if (document.fullscreenElement && document.exitFullscreen) {
                    try { document.exitFullscreen().catch(function(){}); } catch (e) {}
                  }
                  var style = document.getElementById('slm-landscape-fit-style');
                  if (style && style.parentNode) style.parentNode.removeChild(style);
                  window.dispatchEvent(new Event('resize'));
                })();
            """.trimIndent()
        }
        return """
            (function() {
              window.__slmLandscapeMode = true;
              document.documentElement.classList.remove('slm-portrait-guard');
              var css = [
                'html, body { overflow-x: hidden !important; }',
                'html.slm-landscape-video, html.slm-landscape-video body { overflow: hidden !important; background: #000 !important; margin: 0 !important; padding: 0 !important; }',
                'html.slm-landscape-video ytm-mobile-topbar-renderer, html.slm-landscape-video header.mobile-topbar-header, html.slm-landscape-video #header-bar { display: none !important; }',
                'html.slm-landscape-video #player-container-id, html.slm-landscape-video .player-container { position: fixed !important; inset: 0 !important; top: 0 !important; left: 0 !important; width: 100vw !important; height: 100vh !important; max-width: 100vw !important; max-height: 100vh !important; z-index: 9999 !important; background: #000 !important; margin: 0 !important; padding: 0 !important; padding-bottom: 0 !important; }',
                'html.slm-landscape-video ytm-player, html.slm-landscape-video .player-size, html.slm-landscape-video #player, html.slm-landscape-video #movie_player, html.slm-landscape-video .html5-video-player, html.slm-landscape-video .html5-video-container { width: 100% !important; height: 100% !important; max-width: 100vw !important; max-height: 100vh !important; padding-bottom: 0 !important; background: #000 !important; }',
                'html.slm-landscape-video video, html.slm-landscape-video video.html5-main-video { position: absolute !important; inset: 0 !important; left: 0 !important; top: 0 !important; width: 100% !important; height: 100% !important; max-width: 100vw !important; max-height: 100vh !important; object-fit: contain !important; transform: none !important; visibility: visible !important; opacity: 1 !important; }'
              ].join('\n');
              var style = document.getElementById('slm-landscape-fit-style');
              if (!style) {
                style = document.createElement('style');
                style.id = 'slm-landscape-fit-style';
                (document.head || document.documentElement).appendChild(style);
              }
              if (style.textContent !== css) {
                style.textContent = css;
              }
              var video = document.querySelector('video');
              var isWatch = false;
              try {
                var u = new URL(location.href);
                var v = u.searchParams.get('v');
                var parts = u.pathname.split('/').filter(Boolean);
                var hasVid = (v && /^[A-Za-z0-9_-]{11}$/.test(v)) || (parts.length >= 2 && (parts[0] === 'shorts' || parts[0] === 'live' || parts[0] === 'embed') && /^[A-Za-z0-9_-]{11}$/.test(parts[1]));
                isWatch = Boolean(hasVid && video);
              } catch (e) {}
              document.documentElement.classList.toggle('slm-landscape-video', isWatch);
              window.dispatchEvent(new Event('resize'));
              if (isWatch && video) {
                var rect = video.getBoundingClientRect();
                if (rect.width < 50 || rect.height < 50) {
                  document.documentElement.classList.remove('slm-landscape-video');
                  window.dispatchEvent(new Event('resize'));
                }
              }
            })();
        """.trimIndent()
    }
}
