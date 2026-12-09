import http from './http'

export const readStudentAcademicRecords = (signal) =>
  http.get('/api/academic/records', { signal })

export const syncStudentAcademicRecords = (username, password, signal) =>
  http.post(
    '/api/academic/sync',
    { username, password },
    { signal, timeout: 60000 },
  )

export const queryEmptyClassrooms = (params = {}, signal) =>
  http.get('/api/timetable/empty-rooms', { params, signal })

export const syncEmptyClassrooms = (payload, signal) =>
  http.post('/api/timetable/empty-rooms/sync', payload, { signal, timeout: 60000 })
