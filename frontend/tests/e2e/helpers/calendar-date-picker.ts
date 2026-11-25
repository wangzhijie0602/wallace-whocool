import { expect, type Locator, type Page } from '@playwright/test'

export function dateTrigger(scope: Page | Locator, label: string) {
  return scope.getByRole('button', { name: new RegExp(`^选择${label}，`) })
}

export async function openCalendar(page: Page, label: string, scope: Page | Locator = page) {
  await dateTrigger(scope, label).click()
  const picker = page.getByRole('dialog', { name: label + '选择器', exact: true })
  await expect(picker).toBeVisible()
  return picker
}

export async function enterCalendarRange(page: Page, label: string, start: string, end: string) {
  const picker = await openCalendar(page, label)
  await picker.getByRole('button', { name: '按日', exact: true }).click()
  await picker.getByRole('textbox', { name: '开始日期', exact: true }).fill(start)
  await picker.getByRole('textbox', { name: '结束日期', exact: true }).fill(end)
  await picker.getByRole('button', { name: '应用日期', exact: true }).click()
  await expect(picker).toBeHidden()
}

export async function enterCalendarDay(page: Page, label: string, date: string) {
  const picker = await openCalendar(page, label)
  await picker.getByRole('textbox', { name: label, exact: true }).fill(date)
  await picker.getByRole('button', { name: '应用日期', exact: true }).click()
  await expect(picker).toBeHidden()
}

export function calendarDay(picker: Locator, date: string) {
  return picker.getByRole('gridcell', { name: String(Number(date.slice(-2))), exact: true })
    .and(picker.locator('td:not(.prev-month):not(.next-month)'))
}

export async function setCalendarDaySelected(page: Page, label: string, date: string, selected: boolean) {
  const picker = await openCalendar(page, label)
  const cell = calendarDay(picker, date)
  const alreadySelected = /\bselected\b/.test(await cell.getAttribute('class') ?? '')
  if (alreadySelected !== selected) await cell.click()
  await picker.getByRole('button', { name: '完成', exact: true }).click()
  await expect(picker).toBeHidden()
}

export async function expectCalendarDaySelected(page: Page, label: string, date: string) {
  const picker = await openCalendar(page, label)
  await expect(calendarDay(picker, date)).toHaveClass(/\bselected\b/)
  await picker.getByRole('button', { name: '完成', exact: true }).click()
}
