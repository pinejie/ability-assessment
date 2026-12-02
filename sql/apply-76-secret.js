// 一次性脚本：给维度 9 写入易捷宝 1.0 的 client_secret（AES-256-GCM 加密后入库），
// 并把 1.0 的钉钉推送目标追加到 backend/config/secret.yml。
//
// 为什么必须用脚本、不能直接写 SQL：
//   sso_client_secret 存的是 enc:v1: 密文，密文依赖运行时主密钥，SQL 算不出来。
//
// 用法（二选一，都不用手打密钥）：
//   YJ1_DOC=/path/易捷宝接口说明.md node sql/apply-76-secret.js   # 从文档 §7.4 表格解析
//   YJ1_CLIENT_SECRET=... YJ1_PUSH_KEY=... node sql/apply-76-secret.js
//
// 幂等：密文每次不同，但写入的是同一个明文，重复执行结果等价；
//       secret.yml 里的目标块已存在则跳过追加。
const crypto = require('crypto')
const fs = require('fs')
const path = require('path')

// mssql 不是本仓库的依赖，执行前临时装到任意位置即可，用 NODE_PATH 指过来：
//   npm i -g mssql  或  NODE_PATH=/path/to/node_modules node sql/apply-76-secret.js
// 这里不写死某台机器的绝对路径，否则脚本换台机器就跑不了。
function loadMssql() {
  try {
    return require('mssql')
  } catch (e) {
    console.error('找不到 mssql 模块。请先 `npm i mssql`，或用 NODE_PATH 指向已有 node_modules：')
    console.error('  NODE_PATH=/path/to/node_modules node sql/apply-76-secret.js')
    process.exit(1)
  }
}
const sql = loadMssql()

const ROOT = path.resolve(__dirname, '..')
const SECRET_YML = path.join(ROOT, 'backend/config/secret.yml')

let clientSecret = process.env.YJ1_CLIENT_SECRET
let pushKey = process.env.YJ1_PUSH_KEY

// 从对方接口说明文档里取 §7.4（易捷宝 1.0 已提供的信息）那两行，
// 避免人手抄密钥抄错一个字符 —— 这类错误的表现是 INVALID_SECRET，排查要绕很远。
if (!clientSecret && process.env.YJ1_DOC) {
  const doc = fs.readFileSync(process.env.YJ1_DOC, 'utf8')
  const sec = doc.split('### 7.4 易捷宝1.0 已提供的信息')[1]
  if (!sec) {
    console.error('文档里没找到「### 7.4 易捷宝1.0 已提供的信息」小节')
    process.exit(1)
  }
  const pick = (label) => {
    const m = sec.match(new RegExp('\\|\\s*' + label + '\\s*\\|\\s*`([^`]+)`'))
    return m ? m[1] : null
  }
  clientSecret = pick('`client_secret`')
  pushKey = pick('钉钉消息接口 `key`')
}

if (!clientSecret || !pushKey) {
  console.error('缺少 client_secret / 推送 key（用 YJ1_DOC 指向文档，或给 YJ1_CLIENT_SECRET / YJ1_PUSH_KEY）')
  process.exit(1)
}
if (!/^[0-9a-f]{64}$/i.test(clientSecret)) {
  console.error(`client_secret 形态不对：应为 64 位十六进制，当前长度 ${clientSecret.length}`)
  process.exit(1)
}
if (!/^[0-9a-f]{32}$/i.test(pushKey)) {
  console.error(`推送 key 形态不对：应为 32 位十六进制，当前长度 ${pushKey.length}`)
  process.exit(1)
}

const yml = fs.readFileSync(SECRET_YML, 'utf8')

// ---- 从 secret.yml 取主密钥与数据库口令（只在本进程内使用，不打印） ----
function sectionValue(section, key) {
  const lines = yml.split('\n')
  let inSection = false
  for (const line of lines) {
    if (/^[A-Za-z_]/.test(line)) {
      inSection = line.trim() === `${section}:`
      continue
    }
    if (!inSection) continue
    const m = line.match(new RegExp(`^\\s+${key}:\\s*(.+?)\\s*$`))
    if (m) return m[1].replace(/^["']|["']$/g, '')
  }
  return null
}

const masterKeyRaw = sectionValue('integration', 'master-key')
const dbUser = sectionValue('spring', 'username')
const dbPassword = (() => {
  // datasource 的 password 在同一段里，用缩进定位（4 空格，属于 spring.datasource）
  const lines = yml.split('\n')
  const i = lines.findIndex((l) => l.trim() === 'datasource:')
  if (i < 0) return null
  for (let j = i + 1; j < lines.length; j++) {
    const l = lines[j]
    if (/^\s{0,2}\S/.test(l) && l.trim() !== '') return null
    const m = l.match(/^\s+password:\s*(.+?)\s*$/)
    if (m) return m[1].replace(/^["']|["']$/g, '')
  }
  return null
})()

if (!masterKeyRaw || !dbUser || !dbPassword) {
  console.error('未能从 backend/config/secret.yml 解析出 master-key / 数据库账号口令')
  process.exit(1)
}

// ---- 主密钥解码规则与 Java 的 SecretCipher 保持一致 ----
function decodeMasterKey(value) {
  const trimmed = value.trim()
  try {
    const buf = Buffer.from(trimmed, 'base64')
    if (buf.length === 32) return buf
  } catch (e) { /* 不是合法 Base64，按原文处理 */ }
  return Buffer.from(trimmed, 'utf8')
}
const key = decodeMasterKey(masterKeyRaw)
if (key.length !== 32) {
  console.error(`主密钥不是 32 字节（当前 ${key.length}），请检查 integration.master-key`)
  process.exit(1)
}

function encrypt(plain) {
  const iv = crypto.randomBytes(12)
  const cipher = crypto.createCipheriv('aes-256-gcm', key, iv)
  const ct = Buffer.concat([cipher.update(plain, 'utf8'), cipher.final()])
  const tag = cipher.getAuthTag()
  return 'enc:v1:' + Buffer.concat([iv, ct, tag]).toString('base64')
}

function decrypt(stored) {
  const all = Buffer.from(stored.slice('enc:v1:'.length), 'base64')
  const decipher = crypto.createDecipheriv('aes-256-gcm', key, all.subarray(0, 12))
  decipher.setAuthTag(all.subarray(all.length - 16))
  return Buffer.concat([decipher.update(all.subarray(12, all.length - 16)), decipher.final()]).toString('utf8')
}

// 先自证：加密后能解回原文，再动库
const cipherText = encrypt(clientSecret)
if (decrypt(cipherText) !== clientSecret) {
  console.error('自检失败：加密后解不回来，中止（未改库）')
  process.exit(1)
}

const config = {
  server: process.env.DB_HOST || '172.18.28.108',
  port: Number(process.env.DB_PORT) || 1433,
  database: process.env.DB_NAME || 'ecology',
  user: dbUser,
  password: dbPassword,
  options: { encrypt: false, trustServerCertificate: true, enableArithAbort: true },
  pool: { max: 1, min: 0, idleTimeoutMillis: 5000 },
  requestTimeout: 60000,
}

;(async () => {
  const pool = await new sql.ConnectionPool(config).connect()
  try {
    const before = await pool.request().query(
      "SELECT sso_client_id, sso_token_url, sso_redirect_path, push_target, LEN(sso_client_secret) AS len FROM dbo.uf_assess_dimension_integration WHERE dimension_id = 9")
    if (!before.recordset.length) {
      console.error('维度 9 没有集成配置行，请先执行 sql/74、sql/75、sql/76')
      process.exit(1)
    }
    const row = before.recordset[0]
    if (row.sso_client_id !== 'zdyjb' || !String(row.sso_token_url).includes('125.124.239.11')) {
      console.error('维度 9 还不是易捷宝 1.0 的地址，请先执行 sql/76-dimension-9-yijiebao1.sql')
      process.exit(1)
    }

    await pool.request()
      .input('secret', sql.NVarChar(sql.MAX), cipherText)
      .query('UPDATE dbo.uf_assess_dimension_integration SET sso_client_secret = @secret, update_time = SYSDATETIME() WHERE dimension_id = 9')

    const after = await pool.request().query(
      'SELECT sso_client_secret, sso_client_id, sso_redirect_path, push_target FROM dbo.uf_assess_dimension_integration WHERE dimension_id = 9')
    const got = after.recordset[0]
    const roundTrip = decrypt(got.sso_client_secret)
    console.log('维度 9 现状：client_id=%s token_url=%s redirect=%s push_target=%s',
      got.sso_client_id, row.sso_token_url, got.sso_redirect_path, got.push_target)
    console.log('密钥回读校验：%s（密文 %d 字符）',
      roundTrip === clientSecret ? '通过' : '失败', got.sso_client_secret.length)
    if (roundTrip !== clientSecret) process.exit(1)
  } finally {
    await pool.close()
  }

  // ---- secret.yml 追加 1.0 的推送目标（已存在则跳过） ----
  if (yml.includes('yijiebao-ding-1:')) {
    console.log('secret.yml 已有 yijiebao-ding-1，跳过追加')
    return
  }
  const block = [
    '',
    '      # 易捷宝 1.0（维度 9）的独立目标：与 2.0 是两套系统，key 不通用。',
    '      # 对方同样只有 HTTP 明文（125.124.239.11:8086）。',
    '      yijiebao-ding-1:',
    '        url: http://125.124.239.11:8086/ashx/DingMessageHandler.ashx',
    '        key: ' + pushKey,
    '        action: sendassess',
    '        single-title: 立即测评',
    '',
  ].join('\n')
  const out = yml.endsWith('\n') ? yml + block : yml + '\n' + block
  fs.writeFileSync(SECRET_YML, out)
  const written = fs.readFileSync(SECRET_YML, 'utf8')
  const ok = written.includes('yijiebao-ding-1:') &&
    written.includes('key: ' + pushKey) &&
    written.includes('http://125.124.239.11:8086/ashx/DingMessageHandler.ashx')
  console.log('secret.yml 追加推送目标：%s', ok ? '完成' : '失败')
  if (!ok) process.exit(1)
})().catch((e) => {
  console.error('执行失败：' + e.message)
  process.exit(1)
})
