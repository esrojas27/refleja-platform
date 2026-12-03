# Bienvenida visual y logo por organización

## Comportamiento aprobado — 2026-12-03

El diseño conserva los colores azul/celeste, la ilustración del portátil,
el botón «Ingresar a Refleja», la guía y el contacto de Refleja Tu Interior.
Solo el logo de la empresa cambia según la organización de la invitación.
UFINET y su lema ya no son valores fijos de la plantilla. Sin logo, la cabecera
muestra únicamente Refleja. Nombre y credenciales siguen siendo texto copiable.

La guía es común para todas las organizaciones:
https://drive.google.com/file/d/1kky3u0KHF4fN1g1DALHx6wT2Nexi-pVA/view?usp=sharing

No se agregan plazos editoriales de registro ni flujos de activación directa.
Las invitaciones al programa conservan sus reglas actuales.

## Carga del logo y permisos

- Al crear una organización se puede elegir un logo opcional.
- En Programas, el consultor puede abrir «Logo de la organización» para
  cargarlo o reemplazarlo en una organización existente.
- Solo un consultor activo de esa organización puede consultar su configuración
  o modificarla. JWT con otros roles o acceso a otra organización no lo permite.
- PNG/JPEG, hasta 2 MiB y 2048 píxeles por lado. Se verifica el contenido real,
  se elimina metadato y se normaliza a un PNG de 600×200 sin deformar la imagen.
  No se aceptan SVG, PDF ni URLs aportadas por el navegador.
- La creación con logo conserva una única transacción de organización y membresía.
  Si el logo falla, no queda una organización parcial. Si la transacción revierte
  después de guardar el objeto, se elimina únicamente el objeto recién creado.
- Se reutiliza `organizations.logo_s3_key`; no se necesitan migraciones ni
  reemplazar los datos o usuarios actuales.

Los archivos se guardan en un bucket nuevo, exclusivo de logos públicos,
bajo `logos/<organizationUUID>/<assetUUID>.png`. No se usan los buckets de
respaldos ni los archivos privados de participantes. La lectura pública permite
cargar imágenes desde el correo, sin listar ni escribir objetos. Las claves
son inmutables; al cambiar el logo, los correos antiguos conservan su imagen.

## Un diseño, dos formas de envío

`apps/api/src/main/resources/mail/welcome.html.tftpl` es el diseño común:

1. Cuenta nueva o pendiente del cambio inicial: Cognito envía la bienvenida
   combinada. `CustomMessage_AdminCreateUser` recibe el contexto de la
   invitación almacenada y compone la cabecera correspondiente. Cognito sustituye
   sus placeholders; la aplicación y el handler no reciben, generan ni guardan
   contraseñas reales. La clave no lleva puntuación añadida.
2. Cuenta confirmada: SES usa ese mismo diseño, con su logo, correo y la
   instrucción de ingresar con la contraseña habitual. No muestra ni restablece
   contraseñas. Colaborador, Líder y RRHH conservan sus permisos y usan la
   estructura visual común.

`AwsInvitationGateway` consulta el logo por `Invitation.organizationId`,
nunca por una URL de logo enviada por el navegador ni por otra organización
activa en pantalla. Envía a Cognito solo el ID de organización, clave del logo,
nombre del destinatario/organización y origen de acceso configurado.
El handler comprueba que la clave pertenezca al mismo ID antes de construir
la URL del bucket permitido. Sin contexto válido usa únicamente Refleja.

Los enlaces usan los orígenes de los callbacks de Cognito: una invitación de
localhost vuelve a localhost y una de DEV vuelve a su portal. Un origen no
registrado se descarta. Las imágenes generales siempre usan HTTPS público,
también en pruebas locales. Guía, acceso y soporte son enlaces independientes.
La apertura final en pestaña o ventana depende del cliente de correo.

Los reenvíos explícitos, envío por lote, exclusión de enviados y bloqueo de
reenvío de credenciales a cuentas confirmadas se conservan. No se envían correos
por cargar o reemplazar un logo. Los otros mensajes de seguridad de Cognito,
como recuperación de contraseña, se devuelven sin modificación.

## Configuración

En `infra/cognito`, habilitar `enable_organization_branding=true` con
`enable_ses_delivery=true` y configurar
`organization_logo_writer_role_name` para el rol existente de la aplicación.
Se crean el almacenamiento dedicado y el handler; el pool y el app client no
se reemplazan. La autorización de registro permanece administrada.

Terraform publica el bucket en Parameter Store:
`/refleja-tu-interior/dev/ORGANIZATION_LOGOS_BUCKET`.
`deploy-dev-on-instance.sh` lo incorpora al runtime y Compose lo pasa a la API.
Para local, `.env` contiene `ORGANIZATION_LOGOS_BUCKET` y
`INVITATIONS_COMBINED_WELCOME=true` tras habilitar el handler.
`dev.mjs` pasa ambas opciones al backend. Las credenciales siguen usando el
perfil AWS local y el rol EC2 en DEV.

La configuración de AWS está habilitada y la validación local fue aprobada
por el usuario el 2026-12-03, con autorización de commit, push y despliegue.
Local y DEV comparten el pool de Cognito. La publicación se comprueba contra
el commit exacto, el resultado de CI, la revisión en ejecución y su salud;
el push por sí solo no confirma un despliegue.

## Validación y publicación

Las pruebas cubren permisos entre organizaciones, carga inválida, fallo de
almacenamiento, aislamiento de logos para una misma cuenta, escape HTML,
ausencia de contraseñas en cuentas confirmadas y conservación de los estados
de Cognito. La infraestructura se prueba con proveedores simulados y el
handler con eventos ficticios, incluyendo origen local y rechazo de orígenes
desconocidos. No se envían correos en las pruebas automáticas.

Se verificó el renderizador real de AWS con dos organizaciones ficticias y
lectura pública HTTPS de sus logos; los dos objetos de prueba se retiraron
al terminar. No se crearon usuarios ni se modificaron datos de participantes.

La validación local incluye creación con logo, modificación de una organización
existente, bienvenida nueva/reenviada y cuentas ya confirmadas. Los correos
ya recibidos no cambian. Se verificaron 457 pruebas de API y 439 de interfaz,
además de las pruebas específicas, seis de infraestructura y cuatro del handler.

El despliegue completo incluye los PNG generales en
`apps/web/public/email/welcome-v1/`. Deben seguir disponibles para los correos
recibidos. Para la validación inicial se habilitaron esos PNG mediante una ruta
estática del proxy; sus contenedores y release se conservaron. La copia anterior
de Caddyfile está en
`/srv/refleja/application/runtime/welcome-preview/Caddyfile.before`.
Al publicar este incremento, el contenedor web podrá servir los mismos PNG y
la ruta temporal ya no será necesaria. No retirar los recursos versionados.
