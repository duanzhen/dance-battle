import { expect, it, vi } from 'vitest';
import { applyPlayback, queuePlayback, savingPlayback, timerDuration } from './widgetPlayback';

it('只更新指定计时器，保留计划时长，区分暂停、归零和重置', () => {
  const timer = { id: '9007199254740993', type: 'TIMER', dataConfig: '{"minutes":3,"endAt":123}' };
  const other = { ...timer, id: '9007199254740992' };
  const original = other.dataConfig;
  for (const remainMs of [1000, 0, null]) {
    applyPlayback([other, timer], {
      sceneId: '1', widgetId: timer.id, widgetType: 'TIMER', state: { endAt: null, remainMs, minutes: 1 }
    });
    expect(JSON.parse(timer.dataConfig)).toEqual({ minutes: 3, endAt: null, remainMs });
    expect(other.dataConfig).toBe(original);
  }
  expect(timerDuration({ minutes: 3, milliseconds: 5 })).toBe(180005);
});

it('视频状态不能修改素材或其他类型的组件', () => {
  const video = { id: 2, type: 'VIDEO', dataConfig: '{"src":"a"}' };
  const message = { sceneId: '1', widgetId: '2', state: { src: 'b', videoPlaying: false, videoPositionMs: 42 } };
  applyPlayback([video], { ...message, widgetType: 'TIMER' });
  expect(video.dataConfig).toBe('{"src":"a"}');
  applyPlayback([video], { ...message, widgetType: 'VIDEO' });
  expect(JSON.parse(video.dataConfig)).toEqual({ src: 'a', videoPlaying: false, videoPositionMs: 42 });
});

it('同一组件串行保存，不阻塞其他组件', async () => {
  let release!: () => void;
  const wait = new Promise<void>(resolve => { release = resolve; });
  const pause = vi.fn(async () => {});
  const video = vi.fn(async () => {});
  void queuePlayback(1, () => wait);
  const done = queuePlayback('1', pause);
  await queuePlayback(2, video);
  expect(savingPlayback('1')).toBe(true);
  expect(pause).not.toHaveBeenCalled();
  expect(video).toHaveBeenCalledOnce();
  release();
  await done;
  expect(pause).toHaveBeenCalledOnce();
  expect(savingPlayback('1')).toBe(false);
});
