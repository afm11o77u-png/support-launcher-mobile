package com.supportlauncher.mobile.youtube

object YouTubeJsObserver {
    val OBSERVER_SCRIPT = """
        (function() {
          if (window.__slmYtObserverInstalled) return;
          window.__slmYtObserverInstalled = true;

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

          function hookVideo() {
            var video = document.querySelector('video');
            if (video && !video.__slmHooked) {
              video.__slmHooked = true;
              video.addEventListener('pause', function() { report('pause'); });
              video.addEventListener('ended', function() { report('ended'); });
              video.addEventListener('loadedmetadata', applyPendingSeek);
            }
            applyPendingSeek();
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

          setInterval(function() {
            hookVideo();
            report('poll');
          }, 2000);

          hookVideo();
          report('init');
        })();
    """.trimIndent()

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
}
