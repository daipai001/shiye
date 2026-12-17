<script setup lang="ts">
import type { ChatMessage } from '../api/types'

defineProps<{
  message: ChatMessage
}>()

const emit = defineEmits<{
  feedback: [message: ChatMessage, rating: 'UP' | 'DOWN']
}>()
</script>

<template>
  <div class="message-row" :class="message.role.toLowerCase()">
    <div class="message-label">{{ message.role === 'USER' ? '你' : '拾页' }}</div>
    <div class="bubble">
      <div v-if="message.content" class="message-content">{{ message.content }}</div>
      <div v-else-if="message.streaming" class="message-content muted">正在思考…</div>
      <span v-if="message.streaming" class="cursor">▍</span>

      <div
        v-if="message.citations.length && !message.content.includes('没有找到相关内容')"
        class="citations"
      >
        <div
          v-for="citation in message.citations"
          :key="`${message.id}-${citation.rank}`"
          class="citation-card"
        >
          <div class="citation-head">
            <span class="citation-rank">[{{ citation.rank }}]</span>
            <span class="citation-title">{{ citation.title || '未命名资料' }}</span>
            <span class="citation-score">{{ citation.score.toFixed(3) }}</span>
          </div>
          <p class="citation-quote">{{ citation.quote }}</p>
          <div class="citation-foot">字符 {{ citation.charStart }}–{{ citation.charEnd }}</div>
        </div>
      </div>

      <div
        v-if="
          message.role === 'ASSISTANT' &&
          !message.streaming &&
          message.content &&
          !message.id.startsWith('local-')
        "
        class="feedback"
      >
        <button
          type="button"
          :class="{ active: message.feedback === 'UP' }"
          title="有帮助"
          @click="emit('feedback', message, 'UP')"
        >
          👍
        </button>
        <button
          type="button"
          :class="{ active: message.feedback === 'DOWN' }"
          title="没帮助"
          @click="emit('feedback', message, 'DOWN')"
        >
          👎
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped src="./chat-message-item.css"></style>
