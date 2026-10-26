import type { LedgerSummary } from '../types/inventory'

export const inventoryChannel = 'inventory-ledger-changed'
export function notifyLedgerChanged(ledger: LedgerSummary) {
  if (!('BroadcastChannel' in window)) return
  const channel = new BroadcastChannel(inventoryChannel)
  channel.postMessage({ id: ledger.id, accountId: ledger.accountId, documentId: ledger.documentId,
    name: ledger.name, version: ledger.version, updatedAt: ledger.updatedAt })
  channel.close()
}
