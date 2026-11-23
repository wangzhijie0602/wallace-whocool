# 批处理通过 PowerShell 读取 UTF-8 文案，避免 cmd 按当前代码页解析中文。
$message = switch ($env:TASK_ERROR_REASON) {
  'directory' { '[错误] 无法进入前端目录。' }
  'node' { '[错误] PATH 中找不到 Node.js。请安装 Node.js 24 后重新打开终端或文件资源管理器。' }
  'pnpm' { '[错误] PATH 中找不到 pnpm。请安装 pnpm 11.25.0 后重新打开终端或文件资源管理器。' }
  'dependencies' { '[错误] 缺少前端依赖。请执行 pnpm install --frozen-lockfile。' }
}

if ($message) { Write-Host $message }
Write-Host "[错误] 命令执行失败，退出码为 $($env:TASK_EXIT_CODE)。"
