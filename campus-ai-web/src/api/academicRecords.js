import http from './http'

export const readStudentAcademicRecords = (signal) =>
  http.get('/api/academic/records', { signal })

export const syncStudentAcademicRecords = (username, password, signal) =>
  http.post(
    '/api/academic/sync',
    { username, password },
    { signal, timeout: 60000 },
  )
