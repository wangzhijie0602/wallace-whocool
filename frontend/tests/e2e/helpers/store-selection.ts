import { expect, type Page } from '@playwright/test'

export const storeSelector = (page: Page) => page.getByRole('button', { name: /^当前门店：/ })
export const storeMenu = (page: Page) => page.locator('.header-store-menu:visible')

export async function selectStore(page: Page, id: string) {
  await expect(storeMenu(page)).toBeHidden()
  await storeSelector(page).click()
  const menu = storeMenu(page)
  await expect(menu).toBeVisible()
  if (id === 'manage') await menu.getByRole('menuitem', { name: '管理门店', exact: true }).click()
  else await menu.locator(`[data-store-id="${id}"]`).click()
  await expect(menu).toBeHidden()
}
