export interface PlaybackMessage {
  sceneId: string;
  widgetId: string;
  widgetType: 'TIMER' | 'VIDEO';
  state: Record<string, unknown>;
}

type Widget = { id: string | number; type: string; dataConfig: string };

export function applyPlayback(widgets: Widget[] | undefined, message: PlaybackMessage) {
  const widget = widgets?.find(w => String(w.id) === String(message.widgetId));
  if (!widget || widget.type !== message.widgetType || !message.state) return;
  const keys = widget.type === 'TIMER' ? ['endAt', 'remainMs']
    : widget.type === 'VIDEO' ? ['videoPlaying', 'videoStartedAt', 'videoPositionMs', 'videoCarouselIndex'] : [];
  if (!keys.length) return;
  let config;
  try {
    config = JSON.parse(widget.dataConfig || '{}');
  } catch {
    return;
  }
  if (!config || typeof config !== 'object') return;
  for (const key of keys) {
    if (Object.prototype.hasOwnProperty.call(message.state, key)) config[key] = message.state[key];
  }
  widget.dataConfig = JSON.stringify(config);
}

export function timerDuration(config: { hours?: number; minutes?: number; seconds?: number; milliseconds?: number }) {
  return (Number(config.hours || 0) * 3600 + Number(config.minutes || 0) * 60 + Number(config.seconds || 0)) * 1000
    + Number(config.milliseconds || 0);
}

// 同一组件的连续操作按点击顺序落库，不阻塞其他组件。
const writes = new Map<string, Promise<void>>();

export function queuePlayback(id: string | number, save: () => Promise<unknown>) {
  const key = String(id);
  const next = (writes.get(key) ?? Promise.resolve()).then(save).then(() => {}).catch(error => {
    console.warn('播放状态回写失败', error);
  }).finally(() => {
    if (writes.get(key) === next) writes.delete(key);
  });
  writes.set(key, next);
  return next;
}

export const savingPlayback = (id: string) => writes.has(String(id));
