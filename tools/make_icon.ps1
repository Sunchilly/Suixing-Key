# 随行 LOGO：品牌蓝渐变圆角底 + 白色侧视车形 + 三条速度线
# 产出：mipmap-*/ic_launcher.png（旧系统/常规桌面）、mipmap-*/ic_launcher_fg.png（自适应图标前景）
# 用法：pwsh -File tools\make_icon.ps1
Add-Type -AssemblyName System.Drawing.Common
Add-Type -AssemblyName System.Drawing

$root = 'C:\Users\Administrator\WorkBuddy\Suixing-Key'
if ($PSScriptRoot) { $root = Split-Path -Parent $PSScriptRoot }
$res = Join-Path $root 'android\app\src\main\res'
$research = Join-Path $root 'research'
if (-not (Test-Path $research)) { New-Item -ItemType Directory -Path $research | Out-Null }

# 在 512×512 坐标系里画车（白色）+ 速度线，可选是否铺底
function Draw-Car([System.Drawing.Graphics]$g, [double]$k, [double]$ox, [double]$oy) {
    $w = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::White)
    $blue = New-Object System.Drawing.SolidBrush([System.Drawing.ColorTranslator]::FromHtml('#1268E0'))
    function P([double]$x, [double]$y) { New-Object System.Drawing.PointF([float]($ox + $x * $k), [float]($oy + $y * $k)) }

    $car = New-Object System.Drawing.Drawing2D.GraphicsPath
    [System.Drawing.PointF[]]$carPts = @((P 126 330), (P 142 286), (P 198 272), (P 236 208), (P 330 204), (P 376 270), (P 424 286), (P 436 330))
    $car.AddPolygon($carPts)
    $g.FillPath($w, $car)

    $win1 = New-Object System.Drawing.Drawing2D.GraphicsPath
    [System.Drawing.PointF[]]$w1 = @((P 214 264), (P 244 220), (P 286 218), (P 286 264))
    $win1.AddPolygon($w1)
    $win2 = New-Object System.Drawing.Drawing2D.GraphicsPath
    [System.Drawing.PointF[]]$w2 = @((P 298 218), (P 322 217), (P 360 264), (P 298 264))
    $win2.AddPolygon($w2)
    $g.FillPath($blue, $win1)
    $g.FillPath($blue, $win2)

    foreach ($cx in @(196, 372)) {
        $g.FillEllipse($w, [float]($ox + ($cx - 46) * $k), [float]($oy + (330 - 46) * $k), [float](92 * $k), [float](92 * $k))
        $g.FillEllipse($blue, [float]($ox + ($cx - 18) * $k), [float]($oy + (330 - 18) * $k), [float](36 * $k), [float](36 * $k))
    }

    $pen = New-Object System.Drawing.Pen([System.Drawing.Color]::White, [float](18 * $k))
    $pen.StartCap = [System.Drawing.Drawing2D.LineCap]::Round
    $pen.EndCap = [System.Drawing.Drawing2D.LineCap]::Round
    $g.DrawLine($pen, (P 64 214), (P 110 214))
    $g.DrawLine($pen, (P 48 262), (P 110 262))
    $g.DrawLine($pen, (P 64 310), (P 110 310))
}

# 完整图标（含圆角蓝底），方形 bitmaps
function New-FullIcon([int]$size) {
    $bmp = New-Object System.Drawing.Bitmap($size, $size, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.Clear([System.Drawing.Color]::Transparent)
    $r = 120 * $size / 512.0
    $d = $r * 2
    $p = New-Object System.Drawing.Drawing2D.GraphicsPath
    $p.AddArc(0, 0, $d, $d, 180, 90)
    $p.AddArc($size - $d, 0, $d, $d, 270, 90)
    $p.AddArc($size - $d, $size - $d, $d, $d, 0, 90)
    $p.AddArc(0, $size - $d, $d, $d, 90, 90)
    $p.CloseFigure()
    $c1 = [System.Drawing.ColorTranslator]::FromHtml('#0A5AD6')
    $c2 = [System.Drawing.ColorTranslator]::FromHtml('#3FA9FF')
    $g.FillPath((New-Object System.Drawing.Drawing2D.LinearGradientBrush((New-Object System.Drawing.Rectangle(0, 0, $size, $size)), $c1, $c2, 55)), $p)
    $k = ($size / 512.0) * 1.10
    # 车形在 512 坐标系里的视觉中心约 (281, 267)，按这个居中，车头车尾都不贴边
    $ox = $size / 2.0 - 281 * $k
    $oy = $size / 2.0 - 267 * $k
    Draw-Car $g $k $ox $oy
    $g.Dispose()
    return $bmp
}

# 自适应前景（透明底，内容收在中心 66%，避免被系统裁圆角削掉）
function New-ForeGround([int]$size) {
    $bmp = New-Object System.Drawing.Bitmap($size, $size, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.Clear([System.Drawing.Color]::Transparent)
    $k = ($size / 512.0) * 0.74
    $ox = ($size - 512 * $k) / 2.0
    $oy = $ox
    Draw-Car $g $k $ox $oy
    $g.Dispose()
    return $bmp
}

# 预览母版
$m = New-FullIcon 512
$m.Save((Join-Path $research 'icon_master.png'), [System.Drawing.Imaging.ImageFormat]::Png)
$m.Dispose()

$dens = [ordered]@{ 'mdpi' = 48; 'hdpi' = 72; 'xhdpi' = 96; 'xxhdpi' = 144; 'xxxhdpi' = 192 }
foreach ($k in $dens.Keys) {
    $dir = Join-Path $res ("mipmap-" + $k)
    if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Path $dir | Out-Null }
    $b = New-FullIcon $dens[$k]
    $b.Save((Join-Path $dir 'ic_launcher.png'), [System.Drawing.Imaging.ImageFormat]::Png)
    $b.Dispose()
    # 108dp 画布对应的像素尺寸
    $fgSize = [int]($dens[$k] * 108 / 48)
    $fg = New-ForeGround $fgSize
    $fg.Save((Join-Path $dir 'ic_launcher_fg.png'), [System.Drawing.Imaging.ImageFormat]::Png)
    $fg.Dispose()
}

if (Test-Path (Join-Path $res 'drawable\ic_stat_sx.png')) { Remove-Item (Join-Path $res 'drawable\ic_stat_sx.png') -Force }
"LOGO 完成：$res"
