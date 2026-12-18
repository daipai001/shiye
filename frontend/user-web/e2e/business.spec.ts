import { expect, test } from '@playwright/test'

test.describe('business flow', () => {
  test('register, upload, chat with citation and view usage', async ({ page }) => {
    const email = `e2e-${Date.now()}-${Math.floor(Math.random() * 10000)}@shiye.local`
    const password = 'E2ePassword123'

    await page.goto('/login')
    await page.getByRole('button', { name: '注册', exact: true }).click()
    await page.getByPlaceholder('怎么称呼你（可留空）').fill('E2E User')
    await page.getByPlaceholder('you@example.com').fill(email)
    await page.getByPlaceholder('至少 8 位').fill(password)
    await page.getByPlaceholder('再输入一次').fill(password)
    await page.locator('button.submit').click()

    await expect(page).toHaveURL(/\/library/, { timeout: 20_000 })
    await expect(page.getByRole('heading', { name: '资料库' })).toBeVisible()

    const content = [
      'E2E retrieval validation note.',
      'RAG chunk overlap and citation validation.',
      'The quick brown fox jumps over the lazy dog.',
      '团队知识库切片与引用端到端验证。'
    ]
      .join(' ')
      .repeat(20)
    const fileInput = page.locator('input[type=file]').first()
    await fileInput.setInputFiles({
      name: 'e2e-note.md',
      mimeType: 'text/markdown',
      buffer: Buffer.from(content, 'utf8')
    })

    await expect(page.getByText('e2e-note').first()).toBeVisible({ timeout: 60_000 })

    await page.goto('/chat')
    const composer = page.locator('textarea.composer-input')
    await composer.fill('RAG chunk overlap citation validation')
    await composer.press('Enter')
    await expect(page.locator('.citation-card').first()).toBeVisible({ timeout: 60_000 })

    await page.goto('/usage')
    await expect(page.getByRole('heading', { name: '用量', level: 1 })).toBeVisible()
    const usedTokens = page.locator('.usage-card').first().locator('b')
    await expect(usedTokens).toBeVisible()
    await expect(usedTokens).not.toHaveText('0')
  })

  test('export data and delete account', async ({ page }) => {
    const email = `account-e2e-${Date.now()}-${Math.floor(Math.random() * 10000)}@shiye.local`
    const password = 'E2ePassword123'

    await page.goto('/login')
    await page.getByRole('button', { name: '注册', exact: true }).click()
    await page.getByPlaceholder('怎么称呼你（可留空）').fill('Account E2E')
    await page.getByPlaceholder('you@example.com').fill(email)
    await page.getByPlaceholder('至少 8 位').fill(password)
    await page.getByPlaceholder('再输入一次').fill(password)
    await page.locator('button.submit').click()
    await expect(page).toHaveURL(/\/library/, { timeout: 20_000 })

    await page.goto('/settings')
    await expect(page.getByRole('heading', { name: '数据与账号' })).toBeVisible()

    const downloadPromise = page.waitForEvent('download')
    await page.getByRole('button', { name: '导出 ZIP' }).click()
    const download = await downloadPromise
    expect(download.suggestedFilename()).toMatch(/^shiye-export-\d{4}-\d{2}-\d{2}\.zip$/)

    await page.getByRole('button', { name: '注销账号' }).click()
    await page.getByPlaceholder('当前密码').fill(password)
    await page.getByRole('button', { name: '永久注销' }).click()
    await expect(page).toHaveURL(/\/login/, { timeout: 20_000 })
  })

  test('usage trend panel and teams member section smoke', async ({ page }) => {
    const email = `pages-e2e-${Date.now()}-${Math.floor(Math.random() * 10000)}@shiye.local`
    const password = 'E2ePassword123'
    const teamName = `E2E 质量团队 ${Date.now() % 100000}`

    await page.goto('/login')
    await page.getByRole('button', { name: '注册', exact: true }).click()
    await page.locator('form.auth-form input[type=text]').first().fill('E2E Smoke User')
    await page.locator('form.auth-form input[type=email]').fill(email)
    await page.locator('form.auth-form input[type=password]').nth(0).fill(password)
    await page.locator('form.auth-form input[type=password]').nth(1).fill(password)
    await page.locator('button.submit').click()
    await expect(page).toHaveURL(/\/library/, { timeout: 20_000 })

    await page.goto('/usage')
    await expect(page.getByRole('heading', { name: '用量', level: 1 })).toBeVisible()
    await expect(page.locator('.usage-card')).toHaveCount(4)
    await expect(page.getByRole('heading', { name: '用量趋势' })).toBeVisible()
    await expect(page.locator('.trend-panel .trend-totals')).toBeVisible()
    await expect(page.locator('.trend-panel .bar-chart')).toBeVisible()
    await expect(page.locator('.trend-panel .breakdowns')).toBeVisible()
    await expect(page.locator('.trend-panel .muted').first()).toHaveText('暂无调用')

    await page.goto('/teams')
    await expect(page.getByRole('heading', { name: '团队', level: 1 })).toBeVisible()
    await expect(page.getByText('还没有团队。新建一个团队，把需要共享的资料放进去。')).toBeVisible()
    await page.getByRole('button', { name: '新建团队' }).click()
    const dialog = page.locator('.el-dialog').filter({ hasText: '新建团队' })
    await expect(dialog).toBeVisible()
    await dialog.locator('input').first().fill(teamName)
    await dialog.getByRole('button', { name: '创建' }).click()
    await expect(page.locator('.team-detail h2')).toHaveText(teamName)

    const memberRow = page.locator('.member-list .member-row')
    await expect(memberRow).toHaveCount(1)
    await expect(page.locator('.member-head h3')).toHaveText('成员')
    await expect(memberRow.first().locator('.role-owner')).toHaveText('所有者')
    await expect(memberRow.first().locator('.member-main em')).toHaveText('你')
    await expect(page.getByRole('button', { name: '邀请码' })).toBeVisible()
    await expect(page.getByRole('button', { name: '添加成员' })).toBeVisible()
  })
})
