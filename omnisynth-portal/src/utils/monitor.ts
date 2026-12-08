/**
 * 前端监控：采集未捕获异常与未处理 Promise，上报后端事件接口。
 *
 * <p>使用 keepalive 保证页面卸载时仍能送达；上报失败静默丢弃，避免影响业务。</p>
 */
const ENDPOINT = '/api/v1/system/monitor/events'

interface MonitorEvent {
  type: string
  message: string
  url: string
  stack: string
  userAgent: string
}

function report(type: string, message: string, stack = '') {
  const token = localStorage.getItem('omnisynth:token') || ''
  const payload: MonitorEvent = {
    type,
    message: message.slice(0, 500),
    url: location.href,
    stack: stack.slice(0, 4000),
    userAgent: navigator.userAgent
  }
  fetch(ENDPOINT, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {})
    },
    body: JSON.stringify(payload),
    keepalive: true
  }).catch(() => undefined)
}

export function installMonitor() {
  window.addEventListener('error', event => {
    report('error', event.message || 'script error', event.error?.stack || '')
  })
  window.addEventListener('unhandledrejection', event => {
    const reason = event.reason
    report('unhandledrejection',
      reason instanceof Error ? reason.message : String(reason),
      reason instanceof Error ? (reason.stack || '') : '')
  })
}
