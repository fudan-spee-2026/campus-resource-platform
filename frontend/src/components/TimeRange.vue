<script setup lang="ts">
import { CalendarDays, Clock3, ChevronDown } from '@lucide/vue'
import { day, hour, hours, type Slot } from '../model'
function openPicker(event: MouseEvent) {
  const input = event.target as HTMLInputElement
  // Some embedded browsers disallow showPicker. The native control still works.
  try {
    input.showPicker?.()
  } catch {
    input.focus()
  }
}
const slot = defineModel<Slot>({ required: true })
function label(date: string) {
  if (!date) return '选择日期'
  const d = new Date(date + 'T00:00:00Z')
  const weekday =
    date === day() ? '今天' : date === day(1) ? '明天' : '周' + '日一二三四五六'[d.getUTCDay()]
  return d.getUTCMonth() + 1 + ' 月 ' + d.getUTCDate() + ' 日 · ' + weekday
}
</script>
<template>
  <label class="date-field field"
    ><CalendarDays />{{ label(slot.date) }}<ChevronDown class="down" />
    <input
      aria-label="预约日期"
      type="date"
      :min="day()"
      v-model="slot.date"
      required
      @click="openPicker"
    />
  </label>
  <div class="field hour-field">
    <Clock3 />
    <select aria-label="开始时间" v-model="slot.startHour">
      <option v-for="h in hours.slice(0, -1)" :key="h" :value="h">{{ hour(h) }}</option>
    </select>
    <span>至</span>
    <select aria-label="结束时间" v-model="slot.endHour">
      <option v-for="h in hours.slice(1)" :key="h" :value="h">{{ hour(h) }}</option>
    </select>
  </div>
</template>
