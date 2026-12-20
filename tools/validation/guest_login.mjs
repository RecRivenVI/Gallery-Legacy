import assert from "node:assert/strict";
import path from "node:path";
import { chromium } from "playwright";
import { url, output, ready, tap, wait, report } from "./support.mjs";
const b = await chromium.launch({ headless: true });
const c = await b.newContext({ viewport: { width: 1440, height: 900 } });
await c.addInitScript(() => {
  localStorage.setItem("gallery_theme", "dark");
  localStorage.setItem("gallery_manga_enabled", "1");
});
const p = await c.newPage();
const errors = [];
p.on("pageerror", (e) => errors.push(e.message));
const api = async (endpoint, input) => {
  const r =
    input === undefined
      ? await c.request.get(url + "/api/v1/" + endpoint)
      : await c.request.post(url + "/api/v1/" + endpoint, { data: input });
  const x = await r.json();
  assert(r.ok(), JSON.stringify(x));
  return x.data;
};
const a = (
  await api("accounts", {
    name: "访客登录回归 " + Date.now(),
    preferences: { theme: "dark" },
  })
).account;
const works = (await api("works?platform=pixiv&sort=name_asc")).items;
const book = works.find((w) => w.counts.media === 48),
  next = works[works.indexOf(book) + 1];
await api("personal", {
  accountId: a.id,
  work: next.stableId,
  action: "mode",
  text: "continuous",
  rtl: false,
  coverAlone: true,
});
await api("session", { action: "logout" });
try {
  await p.goto(
    url +
      "/#/@all/pixiv?sort=name_asc&view=" +
      encodeURIComponent(book.stableId) +
      "&index=0",
  );
  await ready(p);
  await p.getByRole("button", { name: "阅读方式", exact: true }).waitFor();
  await p.waitForTimeout(400);
  await tap(p.getByRole("button", { name: "收藏", exact: true }));
  await p.getByRole("dialog", { name: "账号", exact: true }).waitFor();
  await tap(p.getByRole("button", { name: a.name, exact: true }));
  await wait(
    async () => (await api("session")).account?.id === a.id,
    "login account",
  );
  await wait(
    async () =>
      (await api("summary?path=" + encodeURIComponent(book.stableId))).personal
        ?.favorite,
    "pending favorite",
  );
  await wait(
    async () => (await api("session")).counts.history > 0,
    "history starts after login",
  );
  await wait(
    async () =>
      (await p.getByRole("dialog", { name: "账号", exact: true }).count()) ===
      0,
    "account panel closes",
  );
  await p.waitForTimeout(250);
  await p.keyboard.press("Shift+ArrowRight");
  await wait(
    () => p.url().includes("view=" + encodeURIComponent(next.stableId)),
    "next cached work",
  );
  await tap(p.getByRole("button", { name: "阅读方式", exact: true }));
  assert.equal(
    await p
      .getByRole("button", { name: "纵向连续", exact: true })
      .getAttribute("aria-pressed"),
    "true",
  );
  await p.screenshot({
    path: path.join(output, "guest-login-restores-reading-dark-desktop.png"),
  });
  // A dismissed sign-in must not later favorite the work on an unrelated login.
  await api("session", { action: "logout" });
  await p.goto(url + "/?guest-return#/@all/pixiv?sort=name_asc&pageSize=24");
  await ready(p);
  const button = (name) => p.getByRole("button", { name, exact: true });
  await button("收藏 " + next.title).waitFor();
  await p.waitForLoadState("networkidle");
  await tap(button("收藏 " + next.title));
  const modal = p.getByRole("dialog", { name: "账号", exact: true });
  await modal.waitFor();
  await p.keyboard.press("Escape");
  await modal.waitFor({ state: "hidden" });
  await tap(button("我的收藏"));
  await modal.waitFor();
  await tap(button(a.name));
  await wait(
    () => p.url().includes("/@my/favorites"),
    "resume the requested personal view",
  );
  // The same book is also visible on the guest platform. The URL changes
  // synchronously, before Compose replaces the previous semantics tree.
  await button("全部收藏 1").waitFor();
  await button(book.title).waitFor();
  const after = await api("summary?path=" + encodeURIComponent(next.stableId));
  assert(!after.personal?.favorite);
  assert.equal(await button(next.title).count(), 0);
  await p.reload();
  await button(book.title).waitFor();
  await p.waitForLoadState("networkidle");
  assert.equal(await button(book.title).count(), 1);
  assert.deepEqual(errors, []);
  report("guest-login-results.json", {
    conclusion: "consistent",
    checks: [
      "guest favorite login",
      "history begins for selected account",
      "neighbor cache reloads account reading mode",
      "cancel guest favorite, resume favorites and reload with session",
    ],
    errors,
  });
} catch (e) {
  await p.screenshot({ path: path.join(output, "guest-login-failure.png") });
  report("guest-login-results.json", {
    conclusion: "different",
    error: e.stack,
    errors,
    aria: await p.locator("body").ariaSnapshot(),
  });
  throw e;
} finally {
  await c.close();
  await b.close();
}
