import { expect, type Page } from '@playwright/test'

export function navigationGroup(page: Page, name: string) {
  return page.getByRole('navigation', { name: '主导航' }).getByRole('button', { name, exact: true })
}

/** 通过触发按钮的 ARIA 关联定位传送到页面根节点的菜单。 */
export async function openNavigationMenu(page: Page, group: string) {
  const trigger = navigationGroup(page, group)
  await trigger.click()
  await expect(trigger).toHaveAttribute('aria-controls', /\S+/)
  const id = await trigger.getAttribute('aria-controls')
  if (!id) throw new Error(`主导航菜单未关联触发按钮：${group}`)
  return page.locator(`[id=${JSON.stringify(id)}]`)
}

export async function navigateFromHeader(page: Page, group: string, name: string) {
  const menu = await openNavigationMenu(page, group)
  await menu.getByRole('menuitem', { name, exact: true }).click()
}
