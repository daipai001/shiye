import { createApp } from 'vue';
import { defineContentScript } from 'wxt/utils/define-content-script';
import { createShadowRootUi } from 'wxt/utils/content-script-ui/shadow-root';
import FloatingApp from './FloatingApp.vue';
import './style.css';

export default defineContentScript({
  matches: ['http://*/*', 'https://*/*'],
  runAt: 'document_idle',
  cssInjectionMode: 'ui',
  async main(ctx) {
    if (!/^https?:$/i.test(location.protocol)) return;
    const ui = await createShadowRootUi(ctx, {
      name: 'shiye-floating',
      position: 'overlay',
      anchor: 'body',
      zIndex: 2147483647,
      onMount(container) {
        const app = createApp(FloatingApp);
        app.mount(container);
        return app;
      },
      onRemove(app) {
        app?.unmount();
      },
    });
    ui.mount();
  },
});
