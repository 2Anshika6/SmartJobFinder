import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { afterEach, beforeEach, test } from 'node:test'
import ts from 'typescript'

const source = await readFile(new URL('../src/api/client.ts', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
})
const { api, setToken, getToken, SESSION_EXPIRED_EVENT } =
  await import(`data:text/javascript;base64,${Buffer.from(outputText).toString('base64')}`)

const fetchOriginal = globalThis.fetch
let expirations

beforeEach(() => {
  const values = new Map()
  globalThis.localStorage = {
    getItem: (key) => values.get(key) ?? null,
    setItem: (key, value) => values.set(key, value),
    removeItem: (key) => values.delete(key),
  }
  globalThis.window = new EventTarget()
  expirations = 0
  window.addEventListener(SESSION_EXPIRED_EVENT, () => { expirations += 1 })
})

afterEach(() => {
  globalThis.fetch = fetchOriginal
})

test('credential failures preserve the server message without expiring a session', async () => {
  globalThis.fetch = async () => Response.json({ detail: 'Invalid email or password' }, { status: 401 })
  await assert.rejects(api.post('/auth/login', {}), { status: 401, message: 'Invalid email or password' })
  assert.equal(expirations, 0)
})

test('a protected 401 expires the session that issued its request', async () => {
  setToken('active-token')
  globalThis.fetch = async (_url, { headers }) => {
    assert.equal(headers.get('Authorization'), 'Bearer active-token')
    return new Response(null, { status: 401 })
  }
  await assert.rejects(api.get('/profile/me'), { status: 401 })
  assert.equal(expirations, 1)
})

test('a late unauthorized response cannot expire a replacement session', async () => {
  setToken('previous-token')
  let reply
  globalThis.fetch = () => new Promise((resolve) => { reply = resolve })
  const request = api.get('/profile/me')
  setToken('replacement-token')
  reply(new Response(null, { status: 401 }))
  await assert.rejects(request, { status: 401 })
  assert.equal(getToken(), 'replacement-token')
  assert.equal(expirations, 0)
})
