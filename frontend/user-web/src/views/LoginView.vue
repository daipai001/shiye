<script setup lang="ts">
import { useLoginView } from '../composables/useLoginView'

const {
  mode,
  email,
  password,
  confirmPassword,
  displayName,
  invitationCode,
  loading,
  forgotOpen,
  forgotEmail,
  sendingReset,
  switchMode,
  openForgot,
  sendPasswordReset,
  submit
} = useLoginView()
</script>

<template>
  <div class="auth-shell">
    <section class="auth-brand">
      <div class="auth-aurora" aria-hidden="true"></div>
      <div class="auth-grid" aria-hidden="true"></div>
      <div class="auth-orb orb-a" aria-hidden="true"></div>
      <div class="auth-orb orb-b" aria-hidden="true"></div>

      <header class="brand-top">
        <span class="brand-mark">拾</span>
        <span class="brand-name">拾页</span>
        <span class="brand-latin">ShiYe</span>
        <span class="brand-badge"><i></i>AI 知识库 · 浏览器插件</span>
      </header>

      <div class="brand-main">
        <div class="eyebrow">YOUR BOOKMARKS, NOW ANSWERABLE</div>
        <h1>把收藏夹，<br />变成<em>会回答</em>的知识库。</h1>
        <p class="brand-desc">
          导入浏览器书签，拾页会自动抓正文、切片、建索引。任意网页点悬浮球，就能基于你的收藏提问，回答带原文引用。
        </p>
        <ul class="brand-points">
          <li><i>01</i><span>导入书签文件夹，自动抓正文、切片、建索引</span></li>
          <li><i>02</i><span>任意网页右下角悬浮球，随时问资料库或当前页面</span></li>
          <li><i>03</i><span>回答带引用，token 和成本在管理后台一目了然</span></li>
        </ul>
      </div>

      <div class="brand-preview">
        <div class="preview-glow" aria-hidden="true"></div>
        <div class="preview-head">
          <span class="mini-logo">拾</span>
          <b>资料库问答</b>
          <span class="mini-pill">DeepSeek-V3</span>
          <span class="mini-pill">引用开启</span>
        </div>
        <div class="mini-msg user">我收藏的文章里，chunk size 一般建议多大？</div>
        <div class="mini-msg ai">
          你收藏的资料里主要有三种倾向：<br />
          1. 按语义段落切，单块 500~800 字，重叠 10%~15%。<span class="mini-cite">[1]</span><br />
          2. 先按标题层级切，再在段内二次切分。<span class="mini-cite">[2]</span>
        </div>
        <div class="mini-cites">
          <span>[1] RAG 切片策略 · 0.87</span>
          <span>[2] 中文长文档 · 0.83</span>
        </div>
        <div class="mini-ball">拾</div>
      </div>

      <footer class="brand-foot">拾页 · 收藏不是终点，能问才是。</footer>
    </section>

    <section class="auth-form-wrap">
      <div class="form-halo" aria-hidden="true"></div>
      <div class="auth-card">
        <div class="mobile-brand">
          <span class="brand-mark">拾</span>
          <div>
            <b>拾页</b>
            <span>把收藏夹变成会回答的知识库</span>
          </div>
        </div>

        <div class="card-eyebrow">
          {{ mode === 'login' ? 'WELCOME BACK' : 'CREATE YOUR LIBRARY' }}
        </div>
        <h2>{{ mode === 'login' ? '登录拾页' : '创建你的知识库' }}</h2>
        <p class="card-sub">
          {{
            mode === 'login' ? '登录后继续管理你的资料库' : '注册后即可使用插件悬浮球和资料库问答'
          }}
        </p>

        <div class="auth-tabs" :class="{ register: mode === 'register' }">
          <span class="tab-indicator" aria-hidden="true"></span>
          <button type="button" :class="{ active: mode === 'login' }" @click="switchMode('login')">
            登录
          </button>
          <button
            type="button"
            :class="{ active: mode === 'register' }"
            @click="switchMode('register')"
          >
            注册
          </button>
        </div>

        <form :key="mode" class="auth-form" novalidate @submit.prevent="submit">
          <label v-if="mode === 'register'" class="field">
            <span>昵称</span>
            <div class="input-wrap">
              <i aria-hidden="true">☺</i>
              <input
                v-model="displayName"
                type="text"
                maxlength="64"
                placeholder="怎么称呼你（可留空）"
              />
            </div>
          </label>

          <label class="field">
            <span>邮箱</span>
            <div class="input-wrap">
              <i aria-hidden="true">@</i>
              <input
                v-model="email"
                type="email"
                autocomplete="email"
                placeholder="you@example.com"
              />
            </div>
          </label>

          <label class="field">
            <span>密码</span>
            <div class="input-wrap">
              <i aria-hidden="true">⌁</i>
              <input
                v-model="password"
                type="password"
                :autocomplete="mode === 'login' ? 'current-password' : 'new-password'"
                placeholder="至少 8 位"
              />
            </div>
          </label>

          <label v-if="mode === 'register'" class="field">
            <span>确认密码</span>
            <div class="input-wrap">
              <i aria-hidden="true">⌁</i>
              <input
                v-model="confirmPassword"
                type="password"
                autocomplete="new-password"
                placeholder="再输入一次"
              />
            </div>
          </label>

          <label v-if="mode === 'register'" class="field">
            <span>邀请码</span>
            <div class="input-wrap">
              <i aria-hidden="true">#</i>
              <input
                v-model="invitationCode"
                type="text"
                maxlength="64"
                placeholder="当前内测必填，请向管理员获取"
              />
            </div>
          </label>

          <button class="submit" type="submit" :disabled="loading">
            <span>{{ loading ? '处理中…' : mode === 'login' ? '登录' : '注册并进入' }}</span>
            <i aria-hidden="true">→</i>
          </button>
          <button v-if="mode === 'login'" class="forgot-link" type="button" @click="openForgot">
            忘记密码？
          </button>
        </form>

        <p v-if="mode === 'register'" class="note">
          当前为邀请制内测，注册需填写邀请码；注册即送 <b>20 万 tokens / 月</b> 试用额度。
        </p>
        <p v-else class="note">
          悬浮球需要登录后使用。未登录时点击悬浮球，会引导你生成一次性授权码。
        </p>

        <p class="terms">
          登录即表示同意
          <router-link to="/terms">服务条款</router-link>
          和
          <router-link to="/privacy">隐私政策</router-link>
          · 资料存储在你的服务端；问答时必要片段会发送给 AI 服务商
        </p>
      </div>
    </section>

    <el-dialog v-model="forgotOpen" title="找回密码" width="380px">
      <p class="forgot-hint">输入注册邮箱，我们会发送重置链接。未配置 SMTP 时不会实际发送邮件。</p>
      <el-input
        v-model="forgotEmail"
        type="email"
        placeholder="you@example.com"
        @keyup.enter="sendPasswordReset"
      />
      <template #footer>
        <el-button @click="forgotOpen = false">取消</el-button>
        <el-button type="primary" :loading="sendingReset" @click="sendPasswordReset"
          >发送重置邮件</el-button
        >
      </template>
    </el-dialog>
  </div>
</template>

<style scoped src="./login-view.css"></style>
