<template>
  <div class="dsh-chat-page">
    <div v-if="showFallback" class="dsh-chat-fallback">
      <p class="dsh-chat-fallback-title">
        <i class="el-icon-warning-outline"></i>
        DSH 对话页加载失败
      </p>
      <p class="dsh-chat-fallback-desc">当前加载地址：{{ dshUrl }}</p>
      <p class="dsh-chat-fallback-desc">
        常见原因：该地址被反向代理跳转到 http（HTTPS 页面下会被浏览器按混合内容拦截）、
        /dsh 未配置反向代理、或 DSH 服务未启动。可先在新窗口打开下面的地址确认。
      </p>
      <div class="dsh-chat-fallback-actions">
        <el-button size="small" type="primary" @click="reload">重新加载</el-button>
        <el-button size="small" @click="openInNewTab">在新窗口打开</el-button>
      </div>
    </div>
    <iframe
      ref="dshFrame"
      class="dsh-chat-frame"
      :src="dshUrl"
      frameborder="0"
      allow="clipboard-read; clipboard-write; fullscreen"
      @load="onFrameLoad"
    ></iframe>
  </div>
</template>

<script lang="ts">
import { Vue, Component } from 'vue-property-decorator';

// iframe 加载超时时间（毫秒），超时后提示排查入口，避免只看到白屏
const LOAD_TIMEOUT = 10000;

/**
 * 计算 DSH 对话页地址
 * 1. 优先使用构建期注入的完整地址（生产可用 VITE_DSH_URL 指向独立域名）
 * 2. 本地开发（localhost / IP 直连）：DSH 独立运行在 3080 端口
 * 3. 生产环境：与 APM 同域，由前置反向代理把 /dsh 转发给 DSH 服务
 *
 * 注意：同域地址必须以 `/` 结尾。否则前置代理会返回 301（Location 常常被写成
 * http://xxx/dsh/），iframe 会因 HTTPS 页面加载 http 资源被判定为混合内容而拦截，
 * 表现为右侧整块白屏。
 */
function resolveDshUrl(): string {
  const { protocol, hostname, host } = window.location;
  const isLocalHost = hostname === 'localhost'
    || /^\d{1,3}(\.\d{1,3}){3}$/.test(hostname)
    || hostname.startsWith('[');
  let url;
  if (isLocalHost) {
    url = `${protocol}//${hostname}:3080/`;
  }else{
    url = `${protocol}//${host}/dsh/`;
  }
  console.log("open dsh ", isLocalHost, url)
  return url;
}

@Component
export default class DshChat extends Vue {
  private dshUrl = resolveDshUrl();

  private loaded = false;

  private showFallback = false;

  private timer: number | null = null;

  public mounted(): void {
    this.startTimer();
  }

  public beforeDestroy(): void {
    this.clearTimer();
  }

  private onFrameLoad(): void {
    this.loaded = true;
    this.showFallback = false;
    this.clearTimer();
  }

  private startTimer(): void {
    this.clearTimer();
    this.timer = window.setTimeout(() => {
      if (!this.loaded) {
        this.showFallback = true;
      }
    }, LOAD_TIMEOUT);
  }

  private clearTimer(): void {
    if (this.timer !== null) {
      window.clearTimeout(this.timer);
      this.timer = null;
    }
  }

  private reload(): void {
    const frame = this.$refs.dshFrame as HTMLIFrameElement | undefined;
    if (!frame) {
      return;
    }
    this.loaded = false;
    this.showFallback = false;
    frame.src = 'about:blank';
    this.$nextTick(() => {
      frame.src = this.dshUrl;
      this.startTimer();
    });
  }

  private openInNewTab(): void {
    window.open(this.dshUrl, '_blank');
  }
}
</script>

<style lang="scss" scoped>
.dsh-chat-page {
  position: relative;
  display: flex;
  flex: 1;
  width: 100%;
  height: 100%;
  min-height: 0;
  overflow: hidden;
}

.dsh-chat-frame {
  flex: 1;
  width: 100%;
  height: 100%;
  border: 0;
  background: #ffffff;
}

.dsh-chat-fallback {
  position: absolute;
  top: 0;
  right: 0;
  z-index: 10;
  max-width: 560px;
  margin: 16px;
  padding: 14px 18px;
  border: 1px solid #f0c8c8;
  border-radius: 6px;
  background: #fdf3f3;
  color: #606266;
  font-size: 12px;
  line-height: 20px;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.08);

  .dsh-chat-fallback-title {
    margin-bottom: 6px;
    color: #c45656;
    font-size: 13px;
    font-weight: 600;
  }

  .dsh-chat-fallback-desc {
    margin-bottom: 4px;
    word-break: break-all;
  }

  .dsh-chat-fallback-actions {
    margin-top: 10px;
  }
}
</style>
