import tailwindcss from '@tailwindcss/vite'
import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: {
    host: '127.0.0.1',
    port: 5173,
    // Same-origin in dev: the browser calls /api, Vite forwards to Spring Boot. No CORS config needed.
    proxy: {
      '/api': 'http://localhost:8080',
    },
    // Vite 5+ rejects requests whose Host header it doesn't recognize. A Cloudflare quick tunnel
    // (cloudflared tunnel --url) forwards the real Host, so its random *.trycloudflare.com subdomain
    // needs to be allowed for temporary public sharing during dev to work at all.
    allowedHosts: ['.trycloudflare.com'],
  },
})
