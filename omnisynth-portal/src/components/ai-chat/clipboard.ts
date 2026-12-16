/**
 * 剪贴板写入（带降级）
 * ------------------------------------------------------------------
 * navigator.clipboard 只在安全上下文（https 或 localhost）可用，
 * 而测试与内网部署常是 http://IP，直接调用会抛错导致「复制失败」。
 * 这里在不可用或失败时回退到隐藏 textarea + execCommand('copy')。
 */
export async function writeClipboard(text: string): Promise<boolean> {
  if (navigator.clipboard && window.isSecureContext) {
    try {
      await navigator.clipboard.writeText(text)
      return true
    } catch {
      // 落到下面的降级方案
    }
  }
  try {
    const el = document.createElement('textarea')
    el.value = text
    // 放到视口外并锁住滚动，避免复制时页面跳动
    el.setAttribute('readonly', '')
    el.style.position = 'fixed'
    el.style.top = '-1000px'
    el.style.opacity = '0'
    document.body.appendChild(el)
    el.select()
    const ok = document.execCommand('copy')
    document.body.removeChild(el)
    return ok
  } catch {
    return false
  }
}
