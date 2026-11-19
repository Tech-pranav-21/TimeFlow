# PowerShell script to generate high-resolution 1200x630 Open Graph sharing image for TimeFlow
Add-Type -AssemblyName System.Drawing
$width = 1200
$height = 630
$bmp = New-Object System.Drawing.Bitmap($width, $height, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
$g = [System.Drawing.Graphics]::FromImage($bmp)
$g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
$g.TextRenderingHint = [System.Drawing.Text.TextRenderingHint]::AntiAliasGridFit
$g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic

# Background gradient
$bgRect = New-Object System.Drawing.Rectangle(0, 0, $width, $height)
$bgBrush = New-Object System.Drawing.Drawing2D.LinearGradientBrush(
    (New-Object System.Drawing.PointF(0, 0)),
    (New-Object System.Drawing.PointF($width, $height)),
    [System.Drawing.ColorTranslator]::FromHtml('#0a0f1d'),
    [System.Drawing.ColorTranslator]::FromHtml('#111827')
)
$g.FillRectangle($bgBrush, $bgRect)
$bgBrush.Dispose()

# Glowing accents in corners
$glowBrush = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb(40, 22, 119, 242))
$g.FillEllipse($glowBrush, -150, -150, 600, 600)
$glowBrush.Dispose()

$glowBrush2 = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb(30, 99, 102, 241))
$g.FillEllipse($glowBrush2, 750, 200, 600, 600)
$glowBrush2.Dispose()

# Subtle grid / border lines
$gridPen = New-Object System.Drawing.Pen([System.Drawing.Color]::FromArgb(25, 255, 255, 255), 1)
$g.DrawRectangle($gridPen, 40, 40, $width - 80, $height - 80)
$gridPen.Dispose()

# Logo Box
$logoRect = New-Object System.Drawing.Rectangle(90, 85, 72, 72)
$logoBrush = New-Object System.Drawing.Drawing2D.LinearGradientBrush(
    (New-Object System.Drawing.PointF(90, 85)),
    (New-Object System.Drawing.PointF(162, 157)),
    [System.Drawing.ColorTranslator]::FromHtml('#2563eb'),
    [System.Drawing.ColorTranslator]::FromHtml('#1d4ed8')
)

# Rounded rectangle helper
$path = New-Object System.Drawing.Drawing2D.GraphicsPath
$r = 18
$d = $r * 2
$path.AddArc(90, 85, $d, $d, 180, 90)
$path.AddArc(90 + 72 - $d, 85, $d, $d, 270, 90)
$path.AddArc(90 + 72 - $d, 85 + 72 - $d, $d, $d, 0, 90)
$path.AddArc(90, 85 + 72 - $d, $d, $d, 90, 90)
$path.CloseFigure()
$g.FillPath($logoBrush, $path)
$logoBrush.Dispose()

# Clock icon inside logo box
$iconPen = New-Object System.Drawing.Pen([System.Drawing.Color]::White, 3.5)
$g.DrawEllipse($iconPen, 108, 103, 36, 36)
# Clock hands
$g.DrawLine($iconPen, 126, 121, 126, 112)
$g.DrawLine($iconPen, 126, 121, 136, 121)
$iconPen.Dispose()

# Brand name
$titleFont = New-Object System.Drawing.Font('Plus Jakarta Sans', 38, [System.Drawing.FontStyle]::Bold, [System.Drawing.GraphicsUnit]::Pixel)
if ($titleFont.FontFamily.Name -ne 'Plus Jakarta Sans') {
    $titleFont.Dispose()
    $titleFont = New-Object System.Drawing.Font('Segoe UI', 38, [System.Drawing.FontStyle]::Bold, [System.Drawing.GraphicsUnit]::Pixel)
}
$whiteBrush = New-Object System.Drawing.SolidBrush([System.Drawing.ColorTranslator]::FromHtml('#f8fafc'))
$g.DrawString('TimeFlow', $titleFont, $whiteBrush, 180, 100)
$titleFont.Dispose()

# Category pill
$pillRect = New-Object System.Drawing.Rectangle(90, 190, 390, 36)
$pillBrush = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb(40, 30, 58, 138))
$pillPen = New-Object System.Drawing.Pen([System.Drawing.Color]::FromArgb(90, 59, 130, 246), 1)
$pillPath = New-Object System.Drawing.Drawing2D.GraphicsPath
$pr = 10
$pd = $pr * 2
$pillPath.AddArc(90, 190, $pd, $pd, 180, 90)
$pillPath.AddArc(90 + 390 - $pd, 190, $pd, $pd, 270, 90)
$pillPath.AddArc(90 + 390 - $pd, 190 + 36 - $pd, $pd, $pd, 0, 90)
$pillPath.AddArc(90, 190 + 36 - $pd, $pd, $pd, 90, 90)
$pillPath.CloseFigure()
$g.FillPath($pillBrush, $pillPath)
$g.DrawPath($pillPen, $pillPath)
$pillBrush.Dispose()
$pillPen.Dispose()

$pillFont = New-Object System.Drawing.Font('Segoe UI', 12, [System.Drawing.FontStyle]::Bold, [System.Drawing.GraphicsUnit]::Pixel)
$pillTextBrush = New-Object System.Drawing.SolidBrush([System.Drawing.ColorTranslator]::FromHtml('#60a5fa'))
$g.DrawString('PERSONAL PRODUCTIVITY & TIME SYSTEM', $pillFont, $pillTextBrush, 108, 200)
$pillFont.Dispose()
$pillTextBrush.Dispose()

# Hero Tagline
$heroFont = New-Object System.Drawing.Font('Plus Jakarta Sans', 44, [System.Drawing.FontStyle]::Bold, [System.Drawing.GraphicsUnit]::Pixel)
if ($heroFont.FontFamily.Name -ne 'Plus Jakarta Sans') {
    $heroFont.Dispose()
    $heroFont = New-Object System.Drawing.Font('Segoe UI', 44, [System.Drawing.FontStyle]::Bold, [System.Drawing.GraphicsUnit]::Pixel)
}
$g.DrawString('Plan your time. Track your work.', $heroFont, $whiteBrush, 90, 245)
$accentBrush = New-Object System.Drawing.SolidBrush([System.Drawing.ColorTranslator]::FromHtml('#38bdf8'))
$g.DrawString('Improve your day.', $heroFont, $accentBrush, 90, 305)
$heroFont.Dispose()
$accentBrush.Dispose()

# Subtitle
$subFont = New-Object System.Drawing.Font('Segoe UI', 18, [System.Drawing.FontStyle]::Regular, [System.Drawing.GraphicsUnit]::Pixel)
$subBrush = New-Object System.Drawing.SolidBrush([System.Drawing.ColorTranslator]::FromHtml('#94a3b8'))
$g.DrawString('An integrated productivity system based on Plan, Do, Track, Analyze, and Improve.', $subFont, $subBrush, 90, 380)
$subFont.Dispose()
$subBrush.Dispose()

# Feature Badges
$features = @('Smart Daily Planning', 'Zero-Fake Stopwatch', 'Adaptive Timetable', 'Skill Roadmaps')
$cardFont = New-Object System.Drawing.Font('Segoe UI', 14, [System.Drawing.FontStyle]::Bold, [System.Drawing.GraphicsUnit]::Pixel)
$cardTextBrush = New-Object System.Drawing.SolidBrush([System.Drawing.ColorTranslator]::FromHtml('#e2e8f0'))
$dotBrush = New-Object System.Drawing.SolidBrush([System.Drawing.ColorTranslator]::FromHtml('#38bdf8'))

for ($i = 0; $i -lt $features.Count; $i++) {
    $fx = 90 + ($i * 258)
    $fy = 445
    $fw = 242
    $fh = 52
    
    $cPath = New-Object System.Drawing.Drawing2D.GraphicsPath
    $cr = 10
    $cd = $cr * 2
    $cPath.AddArc($fx, $fy, $cd, $cd, 180, 90)
    $cPath.AddArc($fx + $fw - $cd, $fy, $cd, $cd, 270, 90)
    $cPath.AddArc($fx + $fw - $cd, $fy + $fh - $cd, $cd, $cd, 0, 90)
    $cPath.AddArc($fx, $fy + $fh - $cd, $cd, $cd, 90, 90)
    $cPath.CloseFigure()
    
    $cBrush = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb(60, 20, 30, 55))
    $cPen = New-Object System.Drawing.Pen([System.Drawing.Color]::FromArgb(60, 59, 130, 246), 1)
    $g.FillPath($cBrush, $cPath)
    $g.DrawPath($cPen, $cPath)
    $cBrush.Dispose()
    $cPen.Dispose()
    
    # Bullet dot
    $g.FillEllipse($dotBrush, $fx + 18, $fy + 22, 8, 8)
    $g.DrawString($features[$i], $cardFont, $cardTextBrush, $fx + 36, $fy + 16)
}
$cardFont.Dispose()
$cardTextBrush.Dispose()
$dotBrush.Dispose()

# Footer URL & Domain
$urlFont = New-Object System.Drawing.Font('Segoe UI', 14, [System.Drawing.FontStyle]::Regular, [System.Drawing.GraphicsUnit]::Pixel)
$urlBrush = New-Object System.Drawing.SolidBrush([System.Drawing.ColorTranslator]::FromHtml('#64748b'))
$g.DrawString('time-flow-jade.vercel.app', $urlFont, $urlBrush, 90, 535)
$badgeFont = New-Object System.Drawing.Font('Segoe UI', 13, [System.Drawing.FontStyle]::Bold, [System.Drawing.GraphicsUnit]::Pixel)
$badgeBrush = New-Object System.Drawing.SolidBrush([System.Drawing.ColorTranslator]::FromHtml('#3b82f6'))
$g.DrawString('SECURE & PRIVATE', $badgeFont, $badgeBrush, $width - 230, 535)
$urlFont.Dispose()
$urlBrush.Dispose()
$badgeFont.Dispose()
$badgeBrush.Dispose()
$whiteBrush.Dispose()

# Save
$outPath = 'frontend/public/og-image.png'
$bmp.Save($outPath, [System.Drawing.Imaging.ImageFormat]::Png)
$g.Dispose()
$bmp.Dispose()
Write-Output "Generated $outPath successfully."
