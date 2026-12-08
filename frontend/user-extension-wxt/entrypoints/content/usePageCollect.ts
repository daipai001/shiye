import { ref } from 'vue';
import { collectPage } from '../../src/lib/api';
import { errorMessage } from '../../src/lib/errors';
import { extractPageContent, pageTitle } from '../../src/lib/page';

export function usePageCollect(isStreaming: () => boolean) {
  const saveTitle = ref('');
  const saveMeta = ref('');
  const saveResult = ref('');
  const saveState = ref<'idle' | 'saving' | 'ok' | 'error'>('idle');

  function updateSaveMeta() {
    saveTitle.value = pageTitle();
    saveMeta.value = `${location.href} · 约 ${extractPageContent().length.toLocaleString()} 字`;
  }

  async function savePage() {
    if (isStreaming() || saveState.value === 'saving') return;
    const content = extractPageContent();
    if (!content || content.length < 50) {
      saveResult.value = '当前页没有提取到有效正文。';
      saveState.value = 'error';
      return;
    }
    saveState.value = 'saving';
    saveResult.value = '';
    try {
      const data = await collectPage({
        url: location.href,
        title: pageTitle(),
        content,
      });
      saveResult.value = data.duplicate
        ? `已经收藏过这篇资料（#${data.articleId}）。`
        : `已收藏并索引（#${data.articleId}），可以去网页端资料库查看。`;
      saveState.value = 'ok';
    } catch (ex) {
      saveResult.value = errorMessage(ex);
      saveState.value = 'error';
    }
  }

  return {
    saveTitle,
    saveMeta,
    saveResult,
    saveState,
    updateSaveMeta,
    savePage,
  };
}
