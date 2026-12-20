<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { X } from '@lucide/vue'
defineProps<{ title: string; error?: string; busy?: boolean }>()
const emit = defineEmits<{ close: [] }>()
const el = ref<HTMLDialogElement>()
onMounted(() => el.value!.showModal())
</script>
<template>
  <dialog
    ref="el"
    :aria-label="title"
    @cancel.prevent="!busy && emit('close')"
    @click.self="!busy && emit('close')"
  >
    <section class="stack">
      <div class="row spread">
        <h2>{{ title }}</h2>
        <button type="button" class="icon" aria-label="关闭" :disabled="busy" @click="emit('close')">
          <X />
        </button>
      </div>
      <p v-if="error" role="alert">{{ error }}</p>
      <slot />
    </section>
  </dialog>
</template>
