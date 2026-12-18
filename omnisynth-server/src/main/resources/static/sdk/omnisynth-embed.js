/*!
 * 万象智合 OmniSynth 渠道嵌入 SDK（T-M11-03）
 *
 * 用法：<script src="https://<平台域名>/sdk/omnisynth-embed.js" data-channel="chn-xxx" data-title="智能助手" data-color="#165DFF" defer></script>
 * 可选属性：
 *   data-channel 必填，渠道 ID
 *   data-title   右下角按钮与面板标题
 *   data-color   主题色 #RRGGBB
 *   data-appkey  渠道要求鉴权时填写应用 AppKey
 *   data-mode    bubble（默认，悬浮按钮）| inline（直接嵌入页面底部区域）
 * 暴露全局 window.OmniSynthEmbed.open() / close() / toggle() 供宿主页面调用。
 */
(function () {
  if (window.OmniSynthEmbed) {
    return;
  }
  var script = document.currentScript || (function () {
    var list = document.getElementsByTagName('script');
    return list[list.length - 1];
  })();
  var channelId = script.getAttribute('data-channel');
  if (!channelId) {
    console.warn('[OmniSynthEmbed] 缺少 data-channel，SDK 未启动');
    return;
  }
  var title = script.getAttribute('data-title') || '智能助手';
  var color = script.getAttribute('data-color') || '#165DFF';
  var appKey = script.getAttribute('data-appkey') || '';
  var mode = script.getAttribute('data-mode') || 'bubble';

  var origin = (function () {
    try {
      return new URL(script.src, location.href).origin;
    } catch (e) {
      return location.origin;
    }
  })();

  var root = document.createElement('div');
  root.setAttribute('data-omnisynth-embed', channelId);

  var panel = document.createElement('div');
  panel.style.cssText = [
    'position:fixed', 'right:24px', 'bottom:96px', 'width:380px', 'height:560px',
    'max-width:calc(100vw - 32px)', 'max-height:calc(100vh - 140px)',
    'background:#fff', 'border-radius:12px', 'overflow:hidden', 'display:none',
    'box-shadow:0 8px 32px rgba(0,0,0,.16)', 'z-index:2147483001'
  ].join(';');

  var iframe = document.createElement('iframe');
  iframe.src = origin + '/embed/' + encodeURIComponent(channelId) +
    (appKey ? '?appKey=' + encodeURIComponent(appKey) : '');
  iframe.title = title;
  iframe.style.cssText = 'width:100%;height:100%;border:0;';
  iframe.setAttribute('allow', 'clipboard-write');
  panel.appendChild(iframe);

  var launcher = document.createElement('button');
  launcher.type = 'button';
  launcher.setAttribute('aria-label', title);
  launcher.style.cssText = [
    'position:fixed', 'right:24px', 'bottom:24px', 'height:52px', 'min-width:52px',
    'padding:0 18px', 'border:0', 'border-radius:26px', 'cursor:pointer',
    'background:' + color, 'color:#fff', 'font-size:14px', 'font-weight:600',
    'box-shadow:0 6px 20px rgba(0,0,0,.18)', 'z-index:2147483002',
    'font-family:-apple-system,BlinkMacSystemFont,"PingFang SC","Microsoft YaHei",sans-serif'
  ].join(';');
  launcher.textContent = title;

  root.appendChild(panel);
  root.appendChild(launcher);

  function open() {
    panel.style.display = 'block';
    launcher.style.display = 'none';
  }
  function close() {
    panel.style.display = 'none';
    launcher.style.display = 'block';
  }
  function toggle() {
    if (panel.style.display === 'block') { close(); } else { open(); }
  }

  launcher.addEventListener('click', open);

  if (mode === 'inline') {
    // 内嵌模式：占满挂载容器，不需要悬浮按钮
    panel.style.cssText = 'position:relative;width:100%;height:100%;min-height:520px;' +
      'background:#fff;border-radius:12px;overflow:hidden;display:block;' +
      'box-shadow:0 2px 12px rgba(0,0,0,.08);';
    launcher.style.display = 'none';
  }

  function mount() {
    if (mode === 'inline') {
      var target = document.querySelector('[data-omnisynth-inline]') || document.body;
      target.appendChild(root);
    } else {
      document.body.appendChild(root);
    }
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', mount);
  } else {
    mount();
  }

  window.OmniSynthEmbed = {
    channelId: channelId,
    open: open,
    close: close,
    toggle: toggle,
    destroy: function () { root.remove(); delete window.OmniSynthEmbed; }
  };
})();
