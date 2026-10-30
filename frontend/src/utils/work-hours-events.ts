const key = 'work-hours:changed'
export function notifyWorkHoursChanged() {
  window.dispatchEvent(new Event(key))
  // 只传递变更信号；员工资料及考勤数据不写入浏览器持久存储。
  try { localStorage.setItem(key, `${Date.now()}-${Math.random()}`) } catch { /* 不影响数据库保存 */ }
}
export function listenWorkHoursChanged(listener: () => void) {
  const storage = (event: StorageEvent) => { if (event.key === key) listener() }
  window.addEventListener(key, listener)
  window.addEventListener('storage', storage)
  return () => { window.removeEventListener(key, listener); window.removeEventListener('storage', storage) }
}
