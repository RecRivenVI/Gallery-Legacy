import { chromium } from "playwright";
import assert from "node:assert/strict";
import { url, ready, tap, wait, report } from "./support.mjs";

const browser = await chromium.launch({
  headless: true,
  channel: process.env.GALLERY_TEST_BROWSER_CHANNEL || undefined,
});
const context = await browser.newContext({
  viewport: { width: 1440, height: 900 },
});
const page = await context.newPage();
const checks = [],
  errors = [];
page.on("pageerror", (error) => errors.push(error.message));
const cdp = await page.context().newCDPSession(page);
const historyIndex = async () =>
  (await cdp.send("Page.getNavigationHistory")).currentIndex;
const button = (name) =>
  page.getByRole("button", { name, exact: typeof name === "string" }).first();
const card = () => button(/^(Abstract Study |\d{4}$)/);
const media = page.locator("[data-gallery-media]");
const list = url + "/#/@all/pixiv?sort=name_asc&pageSize=24";
const query = () => new URLSearchParams(new URL(page.url()).hash.split("?")[1]);
const waitForCover = async () => {
  await wait(
    async () =>
      (await card().count()) && (await card().boundingBox())?.height > 90,
    "cover laid out",
  );
};
const waitForExit = async () =>
  await wait(
    async () => !query().has("view") && (await media.count()) === 0,
    "viewer exited",
  );
// Hold one real API response until the next route is on screen. This
// reproduces out-of-order completion without depending on local disk speed.
async function hold(pattern, matches) {
  const reached = Promise.withResolvers(),
    resume = Promise.withResolvers(),
    finished = Promise.withResolvers();
  let captured = false;
  const listener = async (route) => {
    if (captured || !matches(new URL(route.request().url()).searchParams))
      return route.continue();
    captured = true;
    const response = await route.fetch();
    reached.resolve(true);
    await resume.promise;
    try {
      await route.fulfill({ response });
    } catch (e) {
      if (!route.request().failure()) throw e;
    } finally {
      finished.resolve(true);
    }
  };
  await page.route(pattern, listener);
  return {
    async reached() {
      let ready = false;
      reached.promise.then(() => (ready = true));
      await wait(() => ready, "request held " + pattern);
    },
    async release() {
      resume.resolve();
      await finished.promise;
      await page.unroute(pattern, listener);
    },
  };
}

try {
  const fonts = await hold("**/misans-cdn/index.css", () => true);
  await page.goto(list);
  await fonts.reached();
  const video = page.getByRole("radio", { name: "视频", exact: true });
  let reserved;
  try {
    await ready(page);
    await waitForCover();
    await wait(() => button(/^作者 [1-9]/).count(), "header counts ready");
    reserved = await video.boundingBox();
  } finally {
    await fonts.release();
  }
  await page.waitForLoadState("networkidle");
  const final = await video.boundingBox();
  const x = reserved.x + reserved.width / 2;
  assert(
    x >= final.x && x <= final.x + final.width,
    "late local fonts must not shift the video control away from the pointer",
  );
  checks.push(
    "reserved toolbar space keeps media selection stable during local font loading",
  );
  const initial = await historyIndex(),
    oldTitle = await card().getAttribute("aria-label");
  assert(oldTitle);
  const pending = await hold(
    "**/api/v1/works?*",
    (args) => args.get("platform") === "Fantia" && args.get("pageSize") !== "1",
  );
  await tap(button(/^Fantia /));
  await pending.reached();
  await wait(
    async () => !(await button(oldTitle).count()),
    "old cards removed before new results arrive",
  );
  await pending.release();
  await waitForCover();
  assert.notEqual(await card().getAttribute("aria-label"), oldTitle);
  const fantia = await historyIndex();
  assert.equal(fantia, initial + 1);
  await tap(button(/^Fantia /));
  assert.equal(await historyIndex(), fantia);
  checks.push(
    "no previous cards during a blocked platform request or duplicated history on repeated selection",
  );

  for (let i = 0; i < 3; i++) {
    await tap(card(), 50);
    await wait(
      async () => query().has("view") && (await media.count()),
      "viewer opened",
    );
    assert.equal(await historyIndex(), fantia + 1);
    if (i === 1) await page.goBack();
    else await page.keyboard.press("Escape");
    await waitForExit();
    assert.equal(await historyIndex(), fantia);
  }
  await page.goBack();
  await wait(() => button(oldTitle).count(), "one Back to pixiv");
  assert.equal(await historyIndex(), initial);
  await page.goForward();
  await wait(
    () => page.url().includes("/@all/Fantia"),
    "Forward returns to Fantia",
  );
  await page.goBack();
  await wait(() => button(oldTitle).count(), "pixiv again");
  checks.push(
    "Esc and Back close repeated visits in one step, Forward restores the source",
  );

  const resolve = await hold("**/api/v1/resolve?*", (args) =>
    args.get("path")?.startsWith("/p/pixiv/"),
  );
  await tap(button(oldTitle), 50);
  await resolve.reached();
  await tap(button(/^Fantia /));
  await wait(
    async () => page.url().includes("/@all/Fantia") && (await card().count()),
    "replaced while opening a work",
  );
  await resolve.release();
  await page.waitForTimeout(350);
  assert(!query().has("view"));
  assert.equal(await media.count(), 0);
  await page.goBack();
  await wait(() => button(oldTitle).count(), "return after late response");
  checks.push("late work details cannot reopen a viewer over another platform");

  await tap(button("标签"));
  const allTags = page.getByRole("radio", { name: "所有标签", exact: true });
  const beforeTags = await historyIndex();
  const directory = page.waitForResponse((response) => {
    const target = new URL(response.url());
    return (
      target.pathname === "/api/v1/tags" &&
      target.searchParams.get("sort") === "posts_desc" &&
      target.searchParams.get("platforms") === "pixiv"
    );
  });
  await tap(allTags);
  const ranked = (await (await directory).json()).data;
  assert(ranked.total >= ranked.items.length && ranked.total > 0);
  assert(
    ranked.items.every(
      (tag, i) => !i || tag.workCount <= ranked.items[i - 1].workCount,
    ),
  );
  await wait(
    () => button("包含 " + ranked.items[0].label).count(),
    "first platform tag",
  );
  await tap(page.getByRole("radio", { name: "本页标签", exact: true }));
  assert.equal(await historyIndex(), beforeTags);
  checks.push("browsing ranked platform tags preserves work history");
  await tap(button("包含 a,b"));
  await wait(() => query().has("includeTags"), "included tag with comma");
  await wait(() => button("移除包含 a,b").count(), "selected tag applied");
  await tap(button("排除 a,b"));
  await wait(
    () => query().has("excludeTags") && !query().has("includeTags"),
    "replace include with exclude",
  );
  await wait(() => button("清除筛选").count(), "empty filtered page");
  await wait(
    () => button("移除排除 a,b").count(),
    "excluded tag remains actionable on an empty page",
  );
  await page.goBack();
  await wait(() => button(oldTitle).count(), "Back restores included tag");
  await tap(button("收起标签"));
  await page.goBack();
  await wait(
    async () => !query().has("includeTags") && (await button(oldTitle).count()),
    "Back restores unfiltered page",
  );
  checks.push(
    "tag sign switches atomically and preserves one tag containing a comma",
  );

  await tap(button(oldTitle), 50);
  await wait(
    async () => query().has("view") && (await media.count()),
    "copyable location",
  );
  const direct = page.url();
  await page.keyboard.press("ArrowRight");
  await wait(() => query().get("index") === "1", "second page");
  assert.equal(await historyIndex(), initial + 1);
  await page.keyboard.press("Escape");
  await waitForExit();
  const other = await context.newPage();
  other.on("pageerror", (error) => errors.push(error.message));
  await other.goto(direct);
  await wait(
    () => other.locator("[data-gallery-media]").count(),
    "pasted viewer link",
  );
  await other.keyboard.press("Escape");
  await wait(
    async () =>
      !other.url().includes("view=") &&
      other.url().includes("/@all/pixiv") &&
      !(await other.locator("[data-gallery-media]").count()),
    "direct link closes in place",
  );
  await other.close();
  checks.push("media flips replace the URL and pasted links close in place");

  await page.mouse.move(830, 493);
  await page.mouse.wheel(0, 804);
  await page.waitForTimeout(660);
  const visible = await page
    .getByRole("link", { name: /Synthetic Author/ })
    .evaluateAll((nodes) =>
      nodes
        .map((l, i) => ({ i, y: l.getBoundingClientRect().y }))
        .find((v) => v.y > 160 && v.y < 710),
    );
  assert(visible, "visible author");
  const actor = page
    .getByRole("link", { name: /Synthetic Author/ })
    .nth(visible.i);
  const title = await actor.evaluate((node) =>
    node.closest("[role=button]")?.getAttribute("aria-label"),
  );
  assert(title, "associated work");
  const before = await button(title).boundingBox();
  await tap(actor);
  await wait(() => button("返回上一级").count(), "entered author profile");
  await tap(button("返回上一级"));
  await wait(
    async () => page.url() === list && (await button(title).count()),
    "up restores list",
  );
  await wait(
    async () => Math.abs((await button(title).boundingBox())?.y - before.y) < 2,
    "same card and scroll offset",
  );
  assert.equal(await historyIndex(), initial);
  checks.push(
    "author Up restores all list options and the anchor within two pixels",
  );

  await tap(button("合成文件"));
  await wait(() => button("Unicode folder").count(), "file root");
  const fileRoot = page.url();
  await tap(button("Unicode folder"));
  await wait(() => button("1.png").count(), "file child");
  assert.equal(await button(title).count(), 0);
  await tap(button("1.png"), 50);
  await wait(
    async () => query().has("view") && (await media.count()),
    "file viewer opened",
  );
  await page.keyboard.press("Escape");
  await waitForExit();
  await tap(button("返回上一级"));
  await wait(
    async () =>
      page.url() === fileRoot && (await button("Unicode folder").count()),
    "up restores file root",
  );
  await page.goBack();
  await wait(
    async () => page.url() === list && (await button(title).count()),
    "back to platform",
  );
  assert.equal(await historyIndex(), initial);
  checks.push(
    "files, nested URL with space, viewer, Up, and one Back restore the source",
  );
  assert.deepEqual(errors, []);
  report("navigation-results.json", { checks, errors });
} finally {
  await browser.close();
}
