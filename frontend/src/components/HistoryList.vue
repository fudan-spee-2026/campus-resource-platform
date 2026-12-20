<script setup lang="ts">
import { stamp, appLabels, type Entry } from '../model'
defineProps<{ items: Entry[] }>()
</script>
<template>
  <div class="history">
    <section v-for="(e, i) in items" :key="i">
      <b>{{ appLabels[e.type] || e.type }}</b>
      <p>{{ stamp(e.createdAt) }} · 操作人 {{ e.operatorId }}</p>
      <span v-if="e.comment" class="detail">{{ e.comment }}</span>
    </section>
  </div>
</template>
