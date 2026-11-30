<template>
  <div class="dsh-chat-page">
    <iframe
      ref="dshFrame"
      class="dsh-chat-frame"
      :src="dshUrl"
      frameborder="0"
      allow="clipboard-read; clipboard-write; fullscreen"
    ></iframe>
  </div>
</template>

<script lang="ts">
import { Vue, Component } from 'vue-property-decorator';

const DSH_TOKEN = 'CRGkvHstW-W8kiSUXNFtZk6z1qUDC2ahpswtER44vSk';

function getDshUrl(): string {
  const { protocol, hostname } = window.location;
  const isLocalHost = hostname === 'localhost'
    || /^\d{1,3}(\.\d{1,3}){3}$/.test(hostname)
    || hostname.startsWith('[');
  const host = isLocalHost ? `${hostname}:3080` : `${hostname}/dsh`;
  return `${protocol}//${host}/?token=${DSH_TOKEN}`;
}

@Component
export default class DshChat extends Vue {
  private dshUrl = getDshUrl();
}
</script>

<style lang="scss" scoped>
.dsh-chat-page {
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
</style>
