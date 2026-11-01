import { expect, type Page } from '@playwright/test'

export const accountMenuTrigger = (page: Page) => page.getByRole('button', { name: '账号菜单', exact: true })

export async function accountAction(page: Page, name: '个人主页' | '修改密码' | '退出登录') {
  const menu = page.locator('.header-profile-menu:visible')
  await expect(menu).toBeHidden()
  await accountMenuTrigger(page).click()
  await menu.getByRole('menuitem', { name, exact: true }).click()
  await expect(menu).toBeHidden()
}
