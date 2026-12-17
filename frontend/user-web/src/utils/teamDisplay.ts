export function roleLabel(role: string) {
  if (role === 'OWNER') return '所有者'
  if (role === 'ADMIN') return '管理员'
  return '成员'
}

export function roleClass(role: string) {
  return `role-${role.toLowerCase()}`
}
