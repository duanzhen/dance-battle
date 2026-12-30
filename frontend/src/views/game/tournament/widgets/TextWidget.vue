<template>
  <div class="w-full h-full">
    <!-- 查看模式: 显示文本 -->
    <div v-if="mode !== 'edit'" class="w-full h-full overflow-hidden select-none" :class="{ 'bg-neutral-700/30': bgColor == null }">
      <div :style="textStyle" class="w-full h-full flex items-center justify-center">
        <span class="block w-full whitespace-pre-wrap">{{ text }}</span>
      </div>
    </div>

    <!-- 编辑模式: 显示属性表单 -->
    <div v-else class="text-editor space-y-4 px-2 py-4">
      <section>
        <span class="section-title">文本属性</span>

        <div class="space-y-1">
          <label class="label">内容</label>
          <textarea
            :value="text"
            @change="$emit('update:text', ($event.target as HTMLTextAreaElement).value)"
            class="input-base h-20 resize-none"
            placeholder="请输入文本内容"
          />
        </div>

        <TextInput label="字体大小" :model-value="fontSize" @update:model-value="$emit('update:fontSize', $event)" placeholder="16px" />

        <ColorInput label="文字颜色" :model-value="color" @update:model-value="$emit('update:color', $event)" />
        <ColorInput
          :label="bgColor == null ? '背景颜色（默认灰色，透明度 70%）' : '背景颜色'"
          :model-value="bgColor ?? '#404040'"
          @update:model-value="$emit('update:bgColor', $event)"
        />
        <button v-if="bgColor !== ''" type="button" class="text-xs text-neutral-400 hover:text-white" @click="$emit('update:bgColor', '')">
          设为透明
        </button>

        <SelectInput
          label="字体粗细"
          :model-value="String(fontWeight || 'normal')"
          @update:model-value="$emit('update:fontWeight', $event)"
          :options="[
            { value: 'normal', label: '正常' },
            { value: 'bold', label: '粗体' },
            { value: '100', label: 'Thin' },
            { value: '300', label: 'Light' },
            { value: '500', label: 'Medium' },
            { value: '700', label: 'Bold' },
            { value: '900', label: 'Black' }
          ]"
        />

        <ButtonGroup
          label="对齐方式"
          :model-value="textAlign || 'center'"
          @update:model-value="$emit('update:textAlign', $event)"
          :options="[
            { value: 'left', label: '左对齐' },
            { value: 'center', label: '居中' },
            { value: 'right', label: '右对齐' }
          ]"
        />
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue';
import TextInput from './common/TextInput.vue';
import ColorInput from './common/ColorInput.vue';
import SelectInput from './common/SelectInput.vue';
import ButtonGroup from './common/ButtonGroup.vue';
import { cssSize } from '@/utils/cssSize';

const props = defineProps<{
  text: string;
  fontSize?: string;
  color?: string;
  bgColor?: string;
  fontWeight?: string | number;
  textAlign?: 'left' | 'center' | 'right';
  mode?: 'view' | 'edit';
}>();

defineEmits<{
  'update:text': [value: string];
  'update:fontSize': [value: string];
  'update:bgColor': [value: string];
  'update:color': [value: string];
  'update:fontWeight': [value: string | number];
  'update:textAlign': [value: 'left' | 'center' | 'right'];
}>();

// 计算文本样式 (仅在查看模式使用)
const textStyle = computed(() => ({
  // 字号可能是数字(老数据/新建默认值)或字符串,纯数字必须补单位,否则 CSS 非法被忽略
  fontSize: cssSize(props.fontSize, '16px'),
  backgroundColor: props.bgColor || 'transparent',
  color: props.color || '#ffffff',
  fontWeight: props.fontWeight || 'normal',
  textAlign: props.textAlign || 'center',
  padding: '8px',
  // 保留文本里的换行/连续空格(默认会因为 HTML 空白折叠把换行吃掉)
  whiteSpace: 'pre-wrap' as const,
  lineHeight: 1.25,
  wordBreak: 'break-word' as const,
  overflowWrap: 'break-word' as const
}));
</script>

<style scoped>
.section-title {
  @apply text-xs font-bold text-neutral-400 block mb-3;
}

.label {
  @apply text-[10px] font-bold text-neutral-500 uppercase tracking-wider block mb-1;
}

.input-base {
  @apply w-full bg-neutral-950 border border-neutral-800 rounded px-2 py-2 text-xs text-white focus:border-amber-500 focus:outline-none transition-colors;
}
</style>
