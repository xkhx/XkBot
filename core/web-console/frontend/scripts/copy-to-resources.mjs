#!/usr/bin/env node
/**
 * 把 build/client/ 的产物拷贝到 ../src/main/resources/web/
 * 这样 Ktor staticResources("/", "web") 能直接 serve；jar 打包时也会带上。
 */
import { rm, cp, mkdir } from "node:fs/promises"
import { existsSync } from "node:fs"
import { fileURLToPath } from "node:url"
import path from "node:path"

const here = path.dirname(fileURLToPath(import.meta.url))
const sourceDir = path.resolve(here, "..", "build", "client")
const targetDir = path.resolve(
  here,
  "..",
  "..",
  "src",
  "main",
  "resources",
  "web",
)

if (!existsSync(sourceDir)) {
  console.error(`[copy-to-resources] 源目录不存在: ${sourceDir}`)
  process.exit(1)
}

console.log(`[copy-to-resources] ${sourceDir} → ${targetDir}`)

await rm(targetDir, { recursive: true, force: true })
await mkdir(targetDir, { recursive: true })
await cp(sourceDir, targetDir, { recursive: true })

console.log(`[copy-to-resources] done`)
