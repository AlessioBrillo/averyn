import { useEffect, useState } from 'react'
import { getAvatarUrl } from './api'

/** A person's picture, or nothing: the fetch carries the token, so the image is shown through a `blob:` URL. */
export function Avatar({ userId, present }: { userId: string; present: boolean }) {
  const [url, setUrl] = useState<string | null>(null)
  useEffect(() => {
    if (!present) return
    let made: string | null = null
    let cancelled = false
    getAvatarUrl(userId).then(
      (u) => {
        if (cancelled) URL.revokeObjectURL(u)
        else {
          made = u
          setUrl(u)
        }
      },
      () => undefined, // no picture is not an error worth a message
    )
    return () => {
      cancelled = true
      if (made) URL.revokeObjectURL(made)
    }
  }, [userId, present])
  return url ? <img src={url} alt="" width={48} height={48} style={{ borderRadius: '50%', objectFit: 'cover' }} /> : null
}
