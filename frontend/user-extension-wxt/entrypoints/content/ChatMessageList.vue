<script setup lang="ts">
import type { Citation } from '../../src/lib/types';
import type { UiMessage } from './types';

defineProps<{
  messages: UiMessage[];
  lastQuestion: string;
}>();

defineEmits<{
  feedback: [message: UiMessage, rating: 'UP' | 'DOWN'];
  retry: [message: UiMessage];
  openArticle: [citation: Citation];
}>();
</script>

<template>
  <div v-if="!messages.length" class="chat-empty">
    <span class="empty-mark">拾</span>
    <b>问点什么？</b>
    <p>回答只基于你资料库里的内容，并尽量给出引用。</p>
  </div>
  <div v-for="message in messages" :key="message.id" class="msg" :class="message.role">
    <div class="msg-role">
      {{ message.role === 'user' ? '你' : '拾页' }}
      <span v-if="message.pending"> · 回答中…</span>
      <span v-else-if="message.status === 'ABORTED'"> · 已停止</span>
    </div>
    <div class="bubble">{{ message.content }}</div>
    <div v-if="message.citations.length" class="citations">
      <button
        v-for="(citation, index) in message.citations"
        :key="citation.chunkId || index"
        class="cite"
        @click="$emit('openArticle', citation)"
      >
        <b>[{{ citation.rank || index + 1 }}] {{ citation.title || '引用资料' }}</b>
        <span>{{ citation.quote }}</span>
      </button>
    </div>
    <div v-if="message.role === 'assistant' && !message.pending" class="msg-tools">
      <button
        :class="{ active: message.feedback === 'UP' }"
        @click="$emit('feedback', message, 'UP')"
      >
        有用
      </button>
      <button
        :class="{ active: message.feedback === 'DOWN' }"
        @click="$emit('feedback', message, 'DOWN')"
      >
        没用
      </button>
      <button v-if="message.status === 'FAILED' && lastQuestion" @click="$emit('retry', message)">
        重试
      </button>
    </div>
  </div>
</template>
