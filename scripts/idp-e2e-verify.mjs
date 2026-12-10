// IDP 全链路实测（第五批后端/前端首次上线）。用法：
//   node scripts/idp-e2e-verify.mjs <step>
// step = smoke      注入登录态后打开 P1/P2/移动 M1，截图 + 收集报错
//        initiate   HR（224 吴雪艳）发起计划（真实落库 uf_idp_plan）
//        part1      上级（224）填第一部分：绩效目标 2-3 条 + 优先发展能力项
//        fill       本人（4046）填行动计划草稿：A/B/C 各 1 行（责任人选自己）
//        fill2      上级（224）填行动计划草稿（触发 T2 双方提交→自动置 2 待合并）
//        merge      上级（224）合并终稿：本人行全保留，合并生效
//        review     本人（4046）区间复盘：全选「完成」+ 提交
//        urge       HR（224）催办（幂等验证：连点两次第二次应被拦）
// 测试身份 token 从 /tmp/idp-test/tokens.tsv 读（Sign.java 一次性签发，2h 过期）。
import { chromium } from '/tmp/idp-test/node_modules/playwright/index.mjs';
import { readFileSync } from 'node:fs';

const tokens = Object.fromEntries(
  readFileSync('/tmp/idp-test/tokens.tsv', 'utf8').trim().split('\n').map(l => l.split('\t'))
);
const base = 'http://localhost:3000';
const SHOTS = '/tmp/idp-test';
const step = process.argv[2] || 'smoke';

const browser = await chromium.launch();
const ctx = await browser.newContext({ viewport: { width: 1440, height: 900 } });
const page = await ctx.newPage();
const errors = [];
page.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
page.on('pageerror', e => errors.push('PAGEERROR: ' + e.message));
page.on('requestfailed', r => errors.push('REQFAIL: ' + r.url()));

async function login(uid) {
  await page.goto(base + '/sso/error', { waitUntil: 'domcontentloaded' });
  await page.evaluate(([tok]) => {
    localStorage.setItem('ability-login-v1', tok);
    sessionStorage.clear();
  }, [tokens[String(uid)]]);
}

try {
  if (step === 'smoke') {
    // 高静雯（4046，非管理员，无计划数据）开 PC P1
    await login(4046);
    await page.goto(base + '/idp/plans?p=3', { waitUntil: 'networkidle' });
    await page.waitForTimeout(1500);
    console.log('P1 url:', page.url());
    console.log('P1 h1:', (await page.locator('h1,h2,.idp-title').first().textContent().catch(() => '(none)'))?.trim());
    await page.screenshot({ path: SHOTS + '/s1-pc-plans.png', fullPage: false });

    // 移动 M1 我的计划
    await login(4046);
    await page.goto(base + '/m/idp/my-plan?p=3', { waitUntil: 'networkidle' });
    await page.waitForTimeout(1500);
    await page.setViewportSize({ width: 390, height: 844 });
    await page.screenshot({ path: SHOTS + '/s2-m-myplan.png', fullPage: true });

    // HR 吴雪艳开 P1 看发起入口
    await login(224);
    await page.setViewportSize({ width: 1440, height: 900 });
    await page.goto(base + '/idp/plans?p=3', { waitUntil: 'networkidle' });
    await page.waitForTimeout(1500);
    const btn = page.locator('button:has-text("发起")');
    console.log('HR 发起按钮:', await btn.count());
    await page.screenshot({ path: SHOTS + '/s3-hr-plans.png' });
  }

  if (step === 'initiate') {
    await login(224);
    await page.goto(base + '/idp/plans?p=3', { waitUntil: 'networkidle' });
    await page.waitForTimeout(1200);
    await page.locator('button:has-text("发起")').first().click();
    await page.waitForTimeout(800);

    // D1 弹窗（IdpInitiateDialog）：培养对象/上级是 ResourceAutocomplete——
    // 下拉是组件内 .dropdown-list（非 el-popper 浮层），选项 .dropdown-item 靠 mousedown 选中。
    // 字段顺序：nth(0)=培养对象，nth(1)=年度数字框（默认 2027），nth(2)=直接上级（可留空走 managerid）。
    const dlg = page.locator('.el-dialog').last();
    console.log('dialog title:', await dlg.locator('.el-dialog__title').textContent().catch(() => '(none)'));

    const inputs = dlg.locator('input.el-input__inner');
    console.log('弹窗输入框数:', await inputs.count());

    // 选培养对象：输入 → 等下拉出现 → 按文本精确点选
    await inputs.nth(0).click();
    await inputs.nth(0).fill('高静雯');
    const target = dlg.locator('.resource-autocomplete').first()
      .locator('.dropdown-item:has-text("高静雯")').first();
    await target.waitFor({ state: 'visible', timeout: 8000 }).catch(() => {});
    if (await target.count()) {
      await target.dispatchEvent('mousedown');
      await page.waitForTimeout(500);
      console.log('== 培养对象已选, 输入框值:', await inputs.nth(0).inputValue());
    } else {
      console.log('!! 培养对象下拉未出现');
      await page.screenshot({ path: SHOTS + '/i1-step1.png' });
    }

    // 周期/策略/月份全走默认（2027 年度 + 按月全勾），上级留空走 managerid 自动带出
    await page.screenshot({ path: SHOTS + '/i2-leader.png' });

    // 抓发起接口返回 + 提交（同时全局记录所有 idp 请求，防漏）
    const idpReqs = [];
    page.on('response', r => {
      if (r.url().includes('/idp/')) idpReqs.push(r.request().method() + ' ' + r.url() + ' -> ' + r.status());
    });
    const respPromise = page.waitForResponse(
      r => r.request().method() === 'POST' && r.url().includes('/idp/plans'), { timeout: 15000 }
    ).catch(() => null);
    const okBtn = dlg.locator('button:has-text("发起")').first();
    console.log('确认按钮文本:', (await okBtn.textContent().catch(() => '(none)'))?.trim());
    await okBtn.click();
    // 点击后立刻抓警告（ElMessage 3s 就消失，晚抓会漏）
    await page.waitForTimeout(400);
    const msgEarly = await page.locator('.el-message:visible').allTextContents().catch(() => []);
    if (msgEarly.length) console.log('点击后即时提示:', msgEarly);
    const resp = await respPromise;
    if (resp) {
      console.log('== POST /idp/plans 状态:', resp.status());
      try { console.log('   响应:', (await resp.text()).slice(0, 300)); } catch {}
    } else {
      console.log('!! 未捕获到 POST /idp/plans 请求（可能前端校验拦截）');
      console.log('期间所有 /idp/ 请求:', idpReqs.length ? idpReqs : '无');
      console.log('弹窗是否仍开着:', await dlg.isVisible().catch(() => false));
    }
    await page.waitForTimeout(2000);
    await page.screenshot({ path: SHOTS + '/i3-submitted.png' });
  }
  if (step === 'fill' || step === 'fill2' || step === 'merge') {
    const planId = Number(process.argv[3] || 2);
    const uid = step === 'fill' ? 4046 : 224;
    const roleTag = step === 'fill' ? '本人' : '上级';
    await login(uid);
    await page.goto(base + `/idp/plans/${planId}/fill?p=3`, { waitUntil: 'networkidle' });
    await page.waitForTimeout(1500);
    console.log(`${roleTag} fill 页标题:`, (await page.locator('.idp-fill-title').textContent().catch(() => '(none)'))?.trim());
    console.log(`${roleTag} 视角:`, (await page.locator('.idp-fill-role').textContent().catch(() => '(none)'))?.trim());
    await page.screenshot({ path: SHOTS + `/f-${step}-loaded.png` });

    // 已提交过则先撤回再编辑（撤回限一次；重复跑本步会撞「撤回已用过」）
    const withdrawBtn = page.locator('button:has-text("撤回")');
    if (await withdrawBtn.count()) {
      console.log(`${roleTag} 已有草稿，先撤回进编辑态`);
      await withdrawBtn.first().click();
      await page.waitForTimeout(800);
    }

    // A/B/C 三类各加 1 行（每行：内容 + 衡量 + 完成时间 + 责任人=本人）
    const addBtns = page.locator('button:has-text("+ 添加明细")');
    console.log('添加明细按钮数(A/B/C 三组):', await addBtns.count());
    for (let c = 0; c < 3; c++) {
      await addBtns.nth(c).click();
      await page.waitForTimeout(400);
      const newRows = page.locator('.idp-fill-row');
      const row = newRows.nth(await newRows.count() - 1);
      await row.locator('textarea').fill(`${['A 在岗历练','B 他人辅导','C 课堂学习'][c]}：${roleTag}起草的培养行动（e2e）`);
      await row.locator('input[placeholder="衡量标准（必填）"]').fill(`${roleTag}衡量标准 e2e-${c + 1}`);
      await row.locator('input[placeholder="完成时间"]').click();
      await page.waitForTimeout(400);
      // 日期面板点「今天」——el-date-picker 面板按钮
      await page.locator('.el-picker-panel:visible button:has-text("此刻"), .el-picker-panel:visible td.today').first().click();
      await page.waitForTimeout(400);
      // 责任人：owner select 输入姓名 → mousedown 选第一项（4046 高静雯）
      const os = row.locator('.idp-owner-select input.el-input__inner');
      await os.fill('高静雯');
      await page.waitForTimeout(800);
      const opt = row.locator('.idp-os-dropdown .idp-os-item:has-text("高静雯")').first();
      if (await opt.count()) {
        await opt.dispatchEvent('mousedown');
        await page.waitForTimeout(300);
      } else {
        console.log(`!! 行${c} 责任人下拉未出现`);
      }
    }
    await page.screenshot({ path: SHOTS + `/f-${step}-filled.png` });

    const respPromise = page.waitForResponse(
      r => r.request().method() === 'POST' && r.url().includes('/draft') && !r.url().includes('withdraw'),
      { timeout: 15000 }
    ).catch(() => null);
    await page.locator('button:has-text("提交发展计划")').click();
    await page.waitForTimeout(400);
    console.log('点击后即时提示:', await page.locator('.el-message:visible').allTextContents().catch(() => []));
    const resp = await respPromise;
    if (resp) {
      console.log(`== POST draft(${roleTag}) 状态:`, resp.status());
      try { console.log('   响应:', (await resp.text()).slice(0, 200)); } catch {}
    } else {
      console.log('!! 未捕获 POST draft（可能前端校验拦截）');
      console.log('弹窗可见提示:', await page.locator('.el-message').allTextContents().catch(() => []));
    }
    await page.waitForTimeout(2000);
    await page.screenshot({ path: SHOTS + `/f-${step}-submitted.png` });
  }

  if (step === 'merge') {
    await login(224);
    await page.goto(base + `/idp/plans/${planId}/merge?p=3`, { waitUntil: 'networkidle' });
    await page.waitForTimeout(1500);
    console.log('merge 页标题:', (await page.locator('.idp-merge-title').textContent().catch(() => '(none)'))?.trim());
    console.log('明细汇总:', (await page.locator('.idp-merge-summary').textContent().catch(() => '(none)'))?.trim().slice(0, 120));
    await page.screenshot({ path: SHOTS + '/m1-merge-view.png' });

    const respPromise = page.waitForResponse(
      r => r.request().method() === 'POST' && r.url().includes('/merge'),
      { timeout: 15000 }
    ).catch(() => null);
    await page.locator('button:has-text("合并生效")').click();
    await page.waitForTimeout(400);
    console.log('点击后即时提示:', await page.locator('.el-message:visible').allTextContents().catch(() => []));
    const resp = await respPromise;
    if (resp) {
      console.log('== POST merge 状态:', resp.status());
      try { console.log('   响应:', (await resp.text()).slice(0, 200)); } catch {}
    } else {
      console.log('!! 未捕获 POST merge（可能前端校验拦截）');
      console.log('弹窗可见提示:', await page.locator('.el-message').allTextContents().catch(() => []));
      console.log('缺失标记(is-missing)数量:', await page.locator('.is-missing').count());
    }
    await page.waitForTimeout(2000);
    await page.screenshot({ path: SHOTS + '/m2-merged.png' });
  }

  if (step === 'review') {
    const planId = Number(process.argv[3] || 2);
    await login(4046);
    await page.goto(base + `/idp/reviews/${planId}?p=3`, { waitUntil: 'networkidle' });
    await page.waitForTimeout(1500);
    console.log('review 页标题:', (await page.locator('.idp-review-title').textContent().catch(() => '(none)'))?.trim());
    const tasks = page.locator('.idp-review-task');
    console.log('任务数:', await tasks.count());

    // 全部任务选「完成」并写一句说明
    const n = await tasks.count();
    for (let i = 0; i < n; i++) {
      const task = tasks.nth(i);
      await task.locator('.el-select').click();
      await page.waitForTimeout(500);
      await page.locator('.el-select-dropdown:visible .el-select-dropdown__item:has-text("完成")').first().click();
      await page.waitForTimeout(400);
      await task.locator('textarea').fill(`e2e 复盘说明：任务${i + 1} 已完成`);
    }
    await page.locator('.idp-review-content-field textarea').fill('e2e 整体总结：本区间任务全部按计划完成。');
    await page.screenshot({ path: SHOTS + '/r1-review-filled.png' });

    const respPromise = page.waitForResponse(
      r => r.request().method() === 'POST' && r.url().includes('/reviews'),
      { timeout: 15000 }
    ).catch(() => null);
    await page.locator('button:has-text("提交复盘")').click();
    await page.waitForTimeout(400);
    console.log('点击后即时提示:', await page.locator('.el-message:visible').allTextContents().catch(() => []));
    const resp = await respPromise;
    if (resp) {
      console.log('== POST reviews 状态:', resp.status());
      try { console.log('   响应:', (await resp.text()).slice(0, 200)); } catch {}
    } else {
      console.log('!! 未捕获 POST reviews（可能前端校验拦截）');
    }
    await page.waitForTimeout(2000);
    console.log('提交后 url:', page.url());
    await page.screenshot({ path: SHOTS + '/r2-review-submitted.png' });
  }

  if (step === 'urge') {
    await login(224);
    await page.goto(base + '/idp/plans?p=3', { waitUntil: 'networkidle' });
    await page.waitForTimeout(1500);
    const row = page.locator('.el-table__row:has-text("2027高静雯")').first();
    console.log('目标行找到:', await row.count());
    const urgeBtn = row.locator('button:has-text("催办")');
    console.log('催办按钮可见:', await urgeBtn.count(), '禁用:', await urgeBtn.isDisabled().catch(() => '?'));
    if (await urgeBtn.isDisabled().catch(() => false)) {
      console.log('== 催办按钮 24h 置灰生效（localStorage 记忆）');
      // 清掉记忆再点，验证后端 1h 幂等
      await page.evaluate(() => localStorage.removeItem('idp-urge-at'));
      await page.reload({ waitUntil: 'networkidle' });
      await page.waitForTimeout(1500);
      const row2 = page.locator('.el-table__row:has-text("2027高静雯")').first();
      const btn2 = row2.locator('button:has-text("催办")');
      if (!(await btn2.isDisabled().catch(() => false))) {
        console.log('-- 清除记忆后按钮恢复，点第一次（应成功）');
        await btn2.click();
        await page.waitForTimeout(600);
        await page.locator('.el-dialog:visible button:has-text("确认催办")').click();
        await page.waitForTimeout(600);
        console.log('第一次催办提示:', await page.locator('.el-message:visible').allTextContents().catch(() => []));
        console.log('-- 立刻点第二次（应被后端 1h 幂等拦截）');
        await page.reload({ waitUntil: 'networkidle' });
        await page.waitForTimeout(1500);
        const row3 = page.locator('.el-table__row:has-text("2027高静雯")').first();
        await row3.locator('button:has-text("催办")').click();
        await page.waitForTimeout(600);
        await page.locator('.el-dialog:visible button:has-text("确认催办")').click();
        await page.waitForTimeout(600);
        console.log('第二次催办提示:', await page.locator('.el-message:visible').allTextContents().catch(() => []));
      }
    } else {
      console.log('-- 按钮可用，直接催办');
      await urgeBtn.click();
      await page.waitForTimeout(600);
      await page.locator('.el-dialog:visible button:has-text("确认催办")').click();
      await page.waitForTimeout(600);
      console.log('催办提示:', await page.locator('.el-message:visible').allTextContents().catch(() => []));
    }
    await page.screenshot({ path: SHOTS + '/u1-urged.png' });
  }

  if (step === 'part1') {
    const planId = Number(process.argv[3] || 2);
    await login(224);
    await page.goto(base + `/idp/plans/${planId}/part1?p=3`, { waitUntil: 'networkidle' });
    await page.waitForTimeout(1500);
    console.log('part1 页标题:', (await page.locator('.idp-p1-title').textContent().catch(() => '(none)'))?.trim());

    // 绩效目标默认 3 行，填 2 条（第三行删除，验证 2-3 条边界）
    const goalInputs = page.locator('.idp-goal-row input.el-input__inner');
    console.log('绩效目标行数:', await goalInputs.count());
    await goalInputs.nth(0).fill('完成 2027 年度区域销售指标，达成率 100%');
    await goalInputs.nth(1).fill('独立带教 1 名新人顾问并通过转正答辩');
    await page.locator('.idp-goal-row').nth(2).locator('button:has-text("删除")').click();

    // 能力项：默认 3 行 select 模式（若接口 15 有候选），逐行选能力项 + 目标等级
    const rows = page.locator('.idp-item-row');
    const rowCount = await rows.count();
    console.log('能力项行数:', await rows.count());
    let filled = 0;
    for (let i = 0; i < rowCount && filled < 2; i++) {
      const row = rows.nth(i);
      const sel = row.locator('.el-select').first();
      // placeholder 可能不在 DOM 属性上（el-select 渲染后已变成 value），从内容判断模式
      const ph = await row.locator('input.el-input__inner').first()
        .getAttribute('placeholder').catch(() => null);
      const rowText = (await row.textContent().catch(() => '')) || '';
      const hasSelect = ph ?? (rowText.includes('选择能力项') ? '选择能力项' : null);
      // select 模式：点开能力项下拉选一项（每行错开，避免重复被查重拦下），再选目标等级
      if (hasSelect === '选择能力项') {
        await sel.click();
        await page.waitForTimeout(600);
        const optIdx = filled; // 行 0 选第 1 项，行 1 选第 2 项……保证 itemId 互不相同
        const opt = page.locator('.el-select-dropdown:visible .el-select-dropdown__item').nth(optIdx);
        if (await opt.count()) {
          const itemName = (await opt.textContent())?.trim();
          await opt.click();
          await page.waitForTimeout(600);
          // 目标等级下拉（第二处 el-select）
          const lvSel = row.locator('.el-select').last();
          await lvSel.click();
          await page.waitForTimeout(600);
          const lvOpt = page.locator('.el-select-dropdown:visible .el-select-dropdown__item').last();
          await lvOpt.click().catch(() => {});
          console.log(`行${i}: 选能力项「${itemName}」+ 目标等级`);
          filled++;
        } else {
          console.log(`行${i}: 无候选，跳过`);
        }
      } else if (hasSelect === '手填能力项名') {
        await row.locator('input.el-input__inner').first().fill(`能力项${filled + 1}（手填）`);
        console.log(`行${i}: 手填能力项`);
        filled++;
      }
    }
    if (!filled) console.log('!! 一行能力项都没填上');

    // 抓提交接口
    const respPromise = page.waitForResponse(
      r => r.request().method() === 'POST' && r.url().includes('/part1'), { timeout: 15000 }
    ).catch(() => null);
    await page.locator('button:has-text("确认提交")').click();
    await page.waitForTimeout(400);
    console.log('点击后即时提示:', await page.locator('.el-message:visible').allTextContents().catch(() => []));
    const resp = await respPromise;
    if (resp) {
      console.log('== POST part1 状态:', resp.status());
      try { console.log('   请求体:', (resp.request().postData() || '').slice(0, 400)); } catch {}
      try { console.log('   响应:', (await resp.text()).slice(0, 200)); } catch {}
    } else {
      console.log('!! 未捕获 POST part1（可能前端校验拦截）');
      console.log('弹窗可见提示:', await page.locator('.el-message').allTextContents().catch(() => []));
    }
    await page.waitForTimeout(2000);
    console.log('提交后 url:', page.url());
    await page.screenshot({ path: SHOTS + '/p1-submitted.png' });
  }
} finally {
  console.log('== console/page 错误:', errors.length ? errors.slice(0, 5) : '无');
  await browser.close();
}
