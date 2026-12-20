import { createApp } from 'vue'
import { createRouter, createWebHistory } from 'vue-router'
import App from './App.vue'
import Seats from './pages/Seats.vue'
import { initialize } from './api'
import './style.css'

const router = createRouter({
  history: createWebHistory(),
  scrollBehavior: () => ({ top: 0 }),
  routes: [
    { path: '/', component: Seats },
    { path: '/bookings', component: () => import('./pages/Bookings.vue') },
    { path: '/applications', component: () => import('./pages/Applications.vue') },
    { path: '/repairs', component: () => import('./pages/Repairs.vue') },
    { path: '/manage', component: () => import('./pages/Manage.vue') },
    { path: '/:rest(.*)*', redirect: '/' },
  ],
})
initialize().then(() => createApp(App).use(router).mount('#app'))
