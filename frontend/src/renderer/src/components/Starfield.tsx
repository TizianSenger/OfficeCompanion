import { useEffect, useRef } from 'react'

/** Bildschirmhintergrund: langsam treibende, funkelnde Sterne und ab und zu eine Sternschnuppe. */
export function Starfield() {
  const ref = useRef<HTMLCanvasElement>(null)

  useEffect(() => {
    const canvas = ref.current
    const ctx = canvas?.getContext('2d')
    if (!canvas || !ctx) return
    const stars = Array.from({ length: 260 }, () => ({
      x: Math.random(),
      y: Math.random(),
      z: Math.random() * 0.8 + 0.2,
      p: Math.random() * Math.PI * 2,
      hue: Math.random() < 0.5 ? 220 : 275
    }))
    let shooting: { x: number; y: number; vx: number; vy: number; life: number } | null = null
    let raf = 0
    let last = performance.now()

    const resize = () => {
      const dpr = Math.min(window.devicePixelRatio || 1, 2)
      canvas.width = window.innerWidth * dpr
      canvas.height = window.innerHeight * dpr
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
    }
    window.addEventListener('resize', resize)
    resize()

    const frame = (now: number) => {
      raf = requestAnimationFrame(frame)
      const dt = Math.min(0.05, (now - last) / 1000)
      last = now
      const w = window.innerWidth
      const h = window.innerHeight
      ctx.clearRect(0, 0, w, h)
      for (const s of stars) {
        s.x -= dt * 0.004 * s.z
        if (s.x < 0) s.x += 1
        const a = (0.25 + 0.5 * Math.abs(Math.sin(now / 1000 * (0.6 + s.z) + s.p))) * s.z
        ctx.fillStyle = `hsla(${s.hue}, 90%, 85%, ${a})`
        const size = s.z * 1.6
        ctx.fillRect(s.x * w, s.y * h, size, size)
      }
      if (!shooting && Math.random() < dt * 0.06) {
        shooting = { x: Math.random() * w, y: Math.random() * h * 0.4, vx: -500 - Math.random() * 300, vy: 180 + Math.random() * 120, life: 1 }
      }
      if (shooting) {
        const s = shooting
        s.x += s.vx * dt
        s.y += s.vy * dt
        s.life -= dt * 1.2
        const grad = ctx.createLinearGradient(s.x, s.y, s.x - s.vx * 0.15, s.y - s.vy * 0.15)
        grad.addColorStop(0, `rgba(190, 210, 255, ${Math.max(0, s.life)})`)
        grad.addColorStop(1, 'rgba(190, 210, 255, 0)')
        ctx.strokeStyle = grad
        ctx.lineWidth = 1.5
        ctx.beginPath()
        ctx.moveTo(s.x, s.y)
        ctx.lineTo(s.x - s.vx * 0.15, s.y - s.vy * 0.15)
        ctx.stroke()
        if (s.life <= 0) shooting = null
      }
    }
    raf = requestAnimationFrame(frame)
    return () => {
      cancelAnimationFrame(raf)
      window.removeEventListener('resize', resize)
    }
  }, [])

  return <canvas ref={ref} className="starfield" />
}
