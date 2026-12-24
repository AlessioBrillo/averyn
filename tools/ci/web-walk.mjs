// A person in a real browser, on an instance made for the test (compose-smoke.sh web): sign in at the identity provider,
// import a file, read it, look at the account, sign out. The instance has the social part and the consents off, as the
// managed one has, so it also checks that they are not on any page.
//   node web-walk.mjs <web url> <login name> <password> <track.gpx>
import { chromium } from 'playwright'

const [web, login, password, gpx] = process.argv.slice(2)
const browser = await chromium.launch()
const page = await browser.newPage({ locale: 'en-GB' })
page.setDefaultTimeout(20_000)

// An error of a page, or something the Content-Security-Policy stopped, is a failure even when the page looks right.
const errors = []
page.on('pageerror', (e) => errors.push(e.message))
page.on('console', (m) => {
  if (m.type() === 'error' && /Content.Security.Policy|Refused to/i.test(m.text())) errors.push(m.text())
})

let step = ''
async function check(name, action) {
  step = name
  await action()
  console.log(`  ok   ${name}`)
}
const link = (name) => page.getByRole('link', { name, exact: true })
function expect(ok, why) {
  if (!ok) throw new Error(why)
}

try {
  await check('the invitation opens with no sign-in', async () => {
    await page.goto(`${web}/join`)
    const href = await link('Open the app').getAttribute('href')
    expect(href === `averyn://connect?server=${encodeURIComponent(web)}`, `it proposes ${href}`)
  })
  await check('the sign-in leads back to an empty list', async () => {
    await page.goto(web)
    await page.getByRole('button', { name: 'Sign in' }).click()
    await page.locator('input[name=loginName]').fill(login)
    await page.locator('button[type=submit], #submit-button').first().click()
    await page.locator('input[name=password]').fill(password)
    await page.locator('button[type=submit], #submit-button').first().click()
    // The identity provider offers a second factor to who has none: declined.
    const skip = page.locator('button[name=skip]')
    await skip.or(page.getByText('No activities yet.')).first().waitFor()
    if (await skip.isVisible()) await skip.click()
    await page.getByText('No activities yet.').waitFor()
    expect(new URL(page.url()).pathname === '/', `it ends at ${page.url()}`)
  })
  await check('what the instance does not offer is on no page', async () => {
    expect((await link('Feed').count()) === 0 && (await link(/^People/).count()) === 0, 'there is a social link')
    await page.goto(`${web}/people`)
    await page.getByText('No activities yet.').waitFor()
  })
  await check('an imported file opens with its numbers and its map', async () => {
    await link('Import').click()
    await page.locator('input[type=file]').setInputFiles(gpx)
    await page.getByLabel('Sport').selectOption('RUN')
    await page.getByRole('button', { name: 'Import', exact: true }).click()
    await page.waitForURL(/\/activities\/[0-9a-f-]{36}$/)
    await page.getByText('Moving time').waitFor()
    await page.locator('canvas.maplibregl-canvas').waitFor()
    expect((await page.locator('option[value=link]').count()) === 0, 'the visibility can be changed')
  })
  await check('the list has it', async () => {
    await link('Averyn').click()
    await page.locator('tbody tr').first().waitFor()
    expect((await page.locator('tbody tr').count()) === 1, 'not one row')
    await page.reload() // the session outlives a reload
    await page.locator('tbody tr').first().waitFor()
  })
  await check('the account page, with no consent asked', async () => {
    await link('Account').click()
    await page.getByRole('heading', { name: 'What this server stores' }).waitFor()
    await page.getByRole('button', { name: 'Delete my account' }).waitFor()
    expect((await page.getByText('Sensor data consent').count()) === 0, 'consents are asked')
  })
  await check('the sign-out ends the session at the identity provider too', async () => {
    await page.getByRole('button', { name: 'Sign out' }).click()
    await page.getByRole('button', { name: 'Sign in' }).click()
    await page.locator('input[name=loginName], input[name=password], button[name=userID]').first().waitFor()
  })
  expect(errors.length === 0, `errors in the pages: ${errors.join(' | ')}`)
} catch (e) {
  console.error(`web-walk FAIL: ${step}: ${e.message}\n  at ${new URL(page.url()).pathname}`)
  console.error((await page.locator('body').innerText().catch(() => '')).slice(0, 600))
  process.exitCode = 1
} finally {
  await browser.close()
}
