import { DurableObject } from "cloudflare:workers";

export class RequestLimits extends DurableObject<Record<string, unknown>> {
  constructor(ctx: DurableObjectState, env: Record<string, unknown>) {
    super(ctx, env);
    this.ctx.storage.sql.exec("CREATE TABLE IF NOT EXISTS reservations (at INTEGER NOT NULL)");
    this.ctx.storage.sql.exec("CREATE INDEX IF NOT EXISTS reservations_time ON reservations (at)");
    this.ctx.storage.sql.exec("CREATE TABLE IF NOT EXISTS cooldown (id INTEGER PRIMARY KEY, until INTEGER NOT NULL)");
    this.ctx.storage.sql.exec("CREATE TABLE IF NOT EXISTS verified_profiles (digest TEXT PRIMARY KEY, username TEXT NOT NULL, expires INTEGER NOT NULL)");
  }

  // Each named object handles one budget. Synchronous SQLite calls keep the check
  // and reservation together across concurrent requests and Worker isolates.
  reserve(limit: number, windowSeconds: number): number {
    const now = Date.now();
    const sql = this.ctx.storage.sql;
    const cooldown = sql.exec<{ until: number }>("SELECT until FROM cooldown WHERE id = 1").toArray()[0];
    if (cooldown && cooldown.until > now) return Math.ceil((cooldown.until - now) / 1000);
    const windowMs = windowSeconds * 1000;
    sql.exec("DELETE FROM reservations WHERE at <= ?", now - windowMs);
    const oldest = sql.exec<{ at: number }>(
      "SELECT at FROM reservations ORDER BY at DESC LIMIT 1 OFFSET ?", limit - 1,
    ).toArray()[0];
    if (oldest) return Math.ceil((oldest.at + windowMs - now) / 1000);
    sql.exec("INSERT INTO reservations (at) VALUES (?)", now);
    return 0;
  }

  pause(seconds: number): void {
    this.ctx.storage.sql.exec(
      "INSERT INTO cooldown (id, until) VALUES (1, ?) ON CONFLICT(id) DO UPDATE SET until = MAX(until, excluded.until)",
      Date.now() + seconds * 1000,
    );
  }

  verifiedUsername(digest: string): string | undefined {
    return this.ctx.storage.sql.exec<{ username: string }>(
      "SELECT username FROM verified_profiles WHERE digest = ? AND expires > ?", digest, Date.now(),
    ).toArray()[0]?.username;
  }

  rememberProfile(digest: string, username: string, expires: number): void {
    const sql = this.ctx.storage.sql;
    sql.exec("DELETE FROM verified_profiles WHERE expires <= ?", Date.now());
    sql.exec("INSERT OR REPLACE INTO verified_profiles VALUES (?, ?, ?)", digest, username, expires);
  }
}
