"use client";

import QRCode from "qrcode";
import { FormEvent, useEffect, useMemo, useState } from "react";

type Link = {
  slug: string;
  name: string;
  destination: string;
  utm_source: string;
  utm_medium: string;
  utm_campaign: string;
  clicks: number;
  last_clicked_at?: string;
  updated_at: string;
  public_url: string;
};

type Notice = { type: "success" | "error"; text: string } | null;

export default function Dashboard() {
  const [links, setLinks] = useState<Link[]>([]);
  const [loading, setLoading] = useState(true);
  const [notice, setNotice] = useState<Notice>(null);

  useEffect(() => {
    void loadLinks();
  }, []);

  async function loadLinks() {
    setLoading(true);
    try {
      const response = await fetch("/api/links", {
        cache: "no-store"
      });
      if (!response.ok) throw new Error("Не удалось загрузить ссылки");
      const data = (await response.json()) as { links: Link[] };
      setLinks(data.links);
    } catch (error) {
      setNotice({ type: "error", text: error instanceof Error ? error.message : "Ошибка" });
    } finally {
      setLoading(false);
    }
  }

  async function save(updated: Link) {
    const response = await fetch(`/api/links/${updated.slug}`, {
      method: "PUT",
      headers: {
        "Content-Type": "application/json"
      },
      body: JSON.stringify({
        destination: updated.destination,
        utm_source: updated.utm_source,
        utm_medium: updated.utm_medium,
        utm_campaign: updated.utm_campaign
      })
    });
    const data = await response.json();
    if (!response.ok) throw new Error(data.error ?? "Не удалось сохранить");
    setLinks((current) => current.map((item) => (item.slug === updated.slug ? data : item)));
    setNotice({ type: "success", text: `Ссылка ${updated.name} обновлена` });
  }

  const totalClicks = useMemo(() => links.reduce((sum, link) => sum + link.clicks, 0), [links]);

  return (
    <main className="dashboard">
      <div className="grain" />
      <header className="topbar">
        <Brand />
        <div className="status"><i /> qr.foodsave.kz</div>
      </header>

      <section className="hero">
        <div>
          <p className="eyebrow">LIVE LINKS · {links.length}</p>
          <h1>Маршруты,<br /><em>которые живут.</em></h1>
        </div>
        <div className="totalStat">
          <strong>{formatNumber(totalClicks)}</strong>
          <span>всего переходов</span>
        </div>
      </section>

      {notice && (
        <div className={`notice ${notice.type}`} role="status">
          {notice.text}<button onClick={() => setNotice(null)} aria-label="Закрыть">×</button>
        </div>
      )}

      {loading ? (
        <div className="loading"><span />Загружаем маршруты…</div>
      ) : (
        <section className="linkGrid">
          {links.map((link, index) => (
            <LinkCard key={link.slug} link={link} index={index} onSave={save} onError={(text) => setNotice({ type: "error", text })} />
          ))}
        </section>
      )}

      <footer>
        <span>FoodSave QR · без сторонних редиректоров</span>
        <span>302 · no-store · UTM</span>
      </footer>
    </main>
  );
}

function LinkCard({ link, index, onSave, onError }: { link: Link; index: number; onSave: (link: Link) => Promise<void>; onError: (text: string) => void }) {
  const [draft, setDraft] = useState(link);
  const [qr, setQr] = useState("");
  const [saving, setSaving] = useState(false);

  useEffect(() => setDraft(link), [link]);
  useEffect(() => {
    void QRCode.toDataURL(link.public_url, {
      width: 640,
      margin: 3,
      errorCorrectionLevel: "H",
      color: { dark: "#173e2b", light: "#fffdf4" }
    }).then(setQr);
  }, [link.public_url]);

  async function submit(event: FormEvent) {
    event.preventDefault();
    setSaving(true);
    try {
      await onSave(draft);
    } catch (error) {
      onError(error instanceof Error ? error.message : "Ошибка сохранения");
    } finally {
      setSaving(false);
    }
  }

  return (
    <article className="linkCard" style={{ animationDelay: `${index * 70}ms` }}>
      <div className="cardHead">
        <div className="identity">
          <span className="slug">/{link.slug}</span>
          <h2>{link.name}</h2>
        </div>
        <div className="clicks"><strong>{formatNumber(link.clicks)}</strong><span>переходов</span></div>
      </div>

      <div className="cardBody">
        <div className="qrBox">
          {qr ? <img src={qr} alt={`QR-код ${link.name}`} /> : <div className="qrPlaceholder" />}
          <a href={qr} download={`foodsave-${link.slug}.png`} className={!qr ? "disabled" : ""}>Скачать PNG ↓</a>
        </div>

        <form onSubmit={submit}>
          <label>
            <span>Куда ведёт</span>
            <input type="url" required value={draft.destination} onChange={(e) => setDraft({ ...draft, destination: e.target.value })} />
          </label>
          <div className="utmGrid">
            <label><span>utm_source</span><input value={draft.utm_source} onChange={(e) => setDraft({ ...draft, utm_source: e.target.value })} /></label>
            <label><span>utm_medium</span><input value={draft.utm_medium} onChange={(e) => setDraft({ ...draft, utm_medium: e.target.value })} /></label>
            <label><span>utm_campaign</span><input value={draft.utm_campaign} onChange={(e) => setDraft({ ...draft, utm_campaign: e.target.value })} /></label>
          </div>
          <div className="publicLink">
            <span>{link.public_url}</span>
            <button type="button" onClick={() => void navigator.clipboard.writeText(link.public_url)} aria-label="Скопировать ссылку">⎘</button>
          </div>
          <div className="cardActions">
            <small>{link.last_clicked_at ? `Последний: ${formatDate(link.last_clicked_at)}` : "Пока без переходов"}</small>
            <button className="saveButton" disabled={saving || JSON.stringify(draft) === JSON.stringify(link)}>
              {saving ? "Сохраняем…" : "Сохранить"}
            </button>
          </div>
        </form>
      </div>
    </article>
  );
}

function Brand() {
  return (
    <div className="brand">
      <img src="/leaf.svg" alt="" />
      <span>foodsave<sup>QR</sup></span>
    </div>
  );
}

function formatNumber(value: number) {
  return new Intl.NumberFormat("ru-RU").format(value);
}

function formatDate(value: string) {
  return new Intl.DateTimeFormat("ru-RU", { day: "2-digit", month: "short", hour: "2-digit", minute: "2-digit" }).format(new Date(value));
}
