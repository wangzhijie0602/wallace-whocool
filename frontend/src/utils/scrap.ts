export const scrapStatus = (value: string) => ({ approved: '已审核', approving: '审核中', rejected: '已驳回', unapproved: '未审核', saved: '已保存' })[value] || value || '未标注'
export const scrapQuantity = (value: string) => value.replace(/(\.\d*?[1-9])0+$|\.0+$/, '$1')
export const scrapAwaitingAmounts = (status: string) => ['approving', '审核中'].includes(status.trim().toLocaleLowerCase())
