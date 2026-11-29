-- =========================================================================================
-- Migración V9: Sincronizar usuarios_login.username con clientes.correo_electronico
-- Corrige expedientes cuyo correo fue actualizado previamente por un administrador
-- =========================================================================================

UPDATE usuarios_login u
SET username = LOWER(TRIM(c.correo_electronico)),
    fecha_actualizacion = NOW()
FROM clientes c
WHERE u.id_cliente = c.id_cliente
  AND c.correo_electronico IS NOT NULL
  AND TRIM(c.correo_electronico) <> ''
  AND LOWER(TRIM(u.username)) <> LOWER(TRIM(c.correo_electronico))
  AND NOT EXISTS (
      SELECT 1
      FROM usuarios_login u2
      WHERE LOWER(TRIM(u2.username)) = LOWER(TRIM(c.correo_electronico))
        AND u2.id_usuario <> u.id_usuario
  );
