export const scrapStatus = (value: string) => ({ approved: '督导审批通过', reviewing: '督导审批中', approving: '审核中' })[value] || value || '未标注'
export const scrapQuantity = (value: string) => value.replace(/(\.\d*?[1-9])0+$|\.0+$/, '$1')
export const scrapAwaitingAmounts = (status: string) => ['approving', '审核中'].includes(status.trim().toLocaleLowerCase())
