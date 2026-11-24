import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { createLedgerFromDocument, type InventoryDocument, type LedgerSummary } from '../api/inventory'
import { acknowledgeTaskError, taskChangedEvent } from '../api/background-tasks'
import { errorMessage } from '../api/errors'
import { notifyLedgerChanged } from '../utils/inventory-events'

/** 在当前页等待完整台账生成，再打开可刷新的台账地址。 */
export function useInventoryLedgerLaunch(onCreated?: (ledger: LedgerSummary) => void) {
  const router = useRouter()
  const creatingId = ref<number>()

  async function openDocument(accountId: number, item: Pick<InventoryDocument, 'id' | 'hasDetails'>, signal: AbortSignal, noticeId?: string) {
    if (signal.aborted || creatingId.value !== undefined) return
    creatingId.value = item.id
    try {
      const { ledger, noticeId: ledgerNoticeId } = await createLedgerFromDocument(accountId, item, signal, noticeId)
      if (signal.aborted) return

      onCreated?.(ledger)
      notifyLedgerChanged(ledger)
      window.dispatchEvent(new Event(taskChangedEvent))

      const location = {
        name: 'inventory-ledger',
        params: { accountId, ledgerId: ledger.id },
        query: ledgerNoticeId ? { notice: ledgerNoticeId } : undefined,
      }
      const tab = window.open(router.resolve(location).href, '_blank')
      if (tab) {
        tab.opener = null
      } else {
        // 等待网络请求后可能已失去点击授权。此时直接进入已生成的台账。
        await router.push(location)
      }
    } catch (cause) {
      if (signal.aborted) return
      ElMessage.error(errorMessage(cause))
      acknowledgeTaskError(cause, signal)
    } finally {
      creatingId.value = undefined
    }
  }
  return { creatingId, openDocument }
}
