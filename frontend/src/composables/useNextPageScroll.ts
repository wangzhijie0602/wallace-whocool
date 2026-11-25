import { watchPostEffect } from 'vue'

/** 在滚动区域底部开始一次新的向下滚动时请求下一页。下拉菜单可将 PageDown 绑定到触发控件。 */
export function useNextPageScroll(
  target: () => Window | HTMLElement | null,
  load: () => void,
  keyboardTarget?: () => HTMLElement | null,
) {
  watchPostEffect(onCleanup => {
    const area = target()
    if (!area) return

    const viewport = area === window
    const scrollArea = viewport ? document.scrollingElement ?? document.documentElement : area as HTMLElement
    const keyboardArea = keyboardTarget?.() ?? area
    const atBottom = () => scrollArea.scrollTop + scrollArea.clientHeight >= scrollArea.scrollHeight - 2
    const loadAtBottom = () => {
      if (document.visibilityState === 'visible' && atBottom()) load()
    }
    let lastWheelAt = -Infinity
    let touchY = 0
    let touchStartedAtBottom = false

    const onWheel = (event: WheelEvent) => {
      const now = performance.now()
      // 到达底部的滚动和后续惯性归为同一手势，避免连续请求多页。
      const newGesture = now - lastWheelAt > 200
      lastWheelAt = now
      if (newGesture && event.deltaY > 0) loadAtBottom()
    }
    const onTouchStart = (event: TouchEvent) => {
      touchY = event.touches[0]?.clientY ?? 0
      touchStartedAtBottom = atBottom()
    }
    const onTouchMove = (event: TouchEvent) => {
      const position = event.touches[0]?.clientY ?? touchY
      if (position < touchY && touchStartedAtBottom) {
        touchStartedAtBottom = false
        loadAtBottom()
      }
      touchY = position
    }
    const onKeyDown = (event: KeyboardEvent) => {
      const focusedArea = viewport ? event.target === document.body || event.target === scrollArea : event.target === keyboardArea
      if (!focusedArea || event.repeat || event.defaultPrevented) return
      if (keyboardArea !== area && event.key === 'PageDown') {
        // 下拉组件自身也会处理 PageDown。由滚动容器处理，方向键仍负责选项导航。
        event.preventDefault()
        event.stopImmediatePropagation()
        if (!atBottom()) {
          scrollArea.scrollTop += scrollArea.clientHeight
          return
        }
      } else if (keyboardArea !== area || (event.key !== 'PageDown' && event.key !== 'ArrowDown')) return
      loadAtBottom()
    }

    area.addEventListener('wheel', onWheel as EventListener, { passive: true })
    area.addEventListener('touchstart', onTouchStart as EventListener, { passive: true })
    area.addEventListener('touchmove', onTouchMove as EventListener, { passive: true })
    const captureKey = keyboardArea !== area
    keyboardArea.addEventListener('keydown', onKeyDown as EventListener, captureKey)
    onCleanup(() => {
      area.removeEventListener('wheel', onWheel as EventListener)
      area.removeEventListener('touchstart', onTouchStart as EventListener)
      area.removeEventListener('touchmove', onTouchMove as EventListener)
      keyboardArea.removeEventListener('keydown', onKeyDown as EventListener, captureKey)
    })
  })
}
