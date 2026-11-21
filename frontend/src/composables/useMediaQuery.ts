import { onBeforeUnmount, onMounted, ref } from 'vue'

/** 跟踪媒体查询结果，组件卸载时移除监听。 */
export function useMediaQuery(query: string) {
  const media = window.matchMedia(query)
  const matches = ref(media.matches)
  const update = () => {
    matches.value = media.matches
  }

  onMounted(() => {
    media.addEventListener('change', update)
    update()
  })
  onBeforeUnmount(() => media.removeEventListener('change', update))

  return matches
}
