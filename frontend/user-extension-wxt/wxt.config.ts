import { defineConfig } from 'wxt';

const icon = (size: number) => `icons/icon${size}.png`;
const icons = {
  16: icon(16),
  32: icon(32),
  48: icon(48),
  128: icon(128),
};

export default defineConfig({
  modules: ['@wxt-dev/module-vue'],
  manifest: ({ browser }) => ({
    name: '拾页 ShiYe',
    description: '把收藏夹变成可对话的知识库，支持书签导入、资料库问答、当前页问答和会话历史。',
    minimum_chrome_version: '109',
    permissions: ['bookmarks', 'storage'],
    host_permissions: [
      'https://shiye.myhyw.asia/*',
      'http://localhost:18080/*',
      'http://127.0.0.1:18080/*',
    ],
    ...(browser === 'firefox'
      ? {
          optional_permissions: ['http://*/*', 'https://*/*'],
          browser_action: {
            default_title: '拾页',
            default_icon: icons,
          },
        }
      : {
          optional_host_permissions: ['http://*/*', 'https://*/*'],
        }),
    action: {
      default_title: '拾页',
      default_icon: icons,
    },
    icons,
    browser_specific_settings: {
      gecko: {
        id: 'shiye@myhyw.asia',
        strict_min_version: '109.0',
        data_collection_permissions: {
          required: [
            'authenticationInfo',
            'personallyIdentifyingInfo',
            'personalCommunications',
            'browsingActivity',
            'websiteContent',
            'bookmarksInfo',
          ],
        },
      },
    },
  }),
});
