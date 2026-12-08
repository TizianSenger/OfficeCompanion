export {}

declare global {
  interface BootStatus {
    phase: 'setup' | 'backend' | 'ready' | 'error'
    message: string
    log: string[]
  }

  interface Window {
    /** Nur in Electron vorhanden (nicht im reinen Browser). */
    officeCompanion?: {
      platform: string
      versions: { electron: string; chrome: string }
      boot: {
        get: () => Promise<BootStatus>
        retry: () => Promise<void>
        onStatus: (listener: (status: BootStatus) => void) => () => void
      }
      app: {
        restart: () => Promise<void>
        getKiosk: () => Promise<boolean>
        setKiosk: (on: boolean) => Promise<boolean>
        getKeepAwake: () => Promise<boolean>
        setKeepAwake: (on: boolean) => Promise<boolean>
        quit: () => Promise<void>
      }
      web: {
        fetch: (url: string) => Promise<{ status: number; body: string | null; error: string | null }>
      }
    }
  }
}
