import type { Page } from '@playwright/test'

export function navigationGroup(page: Page, name: string) {
  return page.getByRole('navigation', { name: '主导航' }).getByRole('button', { name, exact: true })
}

export async function openNavigationMenu(page: Page, group: string) {
  const trigger = navigationGroup(page, group)
  await trigger.click()
  const id = await trigger.getAttribute('aria-controls')
  return page.locator(`[id="${id}"]`)
}

export async function navigateFromHeader(page: Page, group: string, name: string) {
  const menu = await openNavigationMenu(page, group)
  await menu.getByRole('menuitem', { name, exact: true }).click()
}
