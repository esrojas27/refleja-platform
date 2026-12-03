# Cognito de desarrollo

Terraform es la fuente de verdad para el User Pool, el app client público y el
dominio administrado de Cognito de RTI-VS1-006. Esta configuración no crea usuarios,
grupos, Identity Pools ni secretos de cliente.

## Invitación con clave temporal y estilos de acceso

### Logo por organización

`enable_organization_branding=true` habilita un bucket dedicado exclusivamente
a logos públicos y un trigger `CustomMessage_AdminCreateUser`. Requiere
`enable_ses_delivery=true`. El trigger usa el mismo diseño HTML de la API y el
contexto de la invitación que transmite el backend: ID de organización, clave
inmutable del logo, nombre y origen de acceso. No recibe contraseñas reales;
Cognito sustituye sus placeholders y conserva el cambio obligatorio inicial.
Sin logo o sin contexto, se muestra únicamente Refleja. No se usan UFINET ni
su lema como valores predeterminados, y los otros mensajes de seguridad no se
modifican.

Configura `organization_logo_writer_role_name` con el rol de la aplicación.
Terraform publica el nombre del bucket en Parameter Store
`/refleja-tu-interior/dev/ORGANIZATION_LOGOS_BUCKET`; el despliegue lo lee para
la API. En local, copia `terraform output -raw organization_logos_bucket` a
`ORGANIZATION_LOGOS_BUCKET` en `.env` y usa
`INVITATIONS_COMBINED_WELCOME=true` después de habilitar el trigger.

Los enlaces de acceso usan únicamente orígenes de los callbacks registrados:
localhost vuelve a localhost; DEV vuelve a su portal. Las imágenes del correo
siempre usan URLs públicas HTTPS, incluso durante pruebas locales. Los logos
anteriores no se borran al reemplazarlos para conservar los correos recibidos.
La política pública permite solamente leer `logos/*` en el nuevo bucket, sin
listar, escribir ni exponer archivos de participantes o respaldos. No hace
público ningún bucket existente.

Validación sin enviar correo: `terraform test` y
`python -m unittest discover -s welcome -p 'test_*.py'`.

### Diseño común y orden de publicación

La bienvenida visual comparte su diseño con SES en
`apps/api/src/main/resources/mail/welcome.html.tftpl`. Para actualizar **solo el
diseño** con el envío combinado ya activo, publica primero API/web y comprueba
los recursos públicos de `/email/welcome-v1/`; después revisa y aplica la
plantilla de Cognito. El despliegue de aplicación no aplica este Terraform.
No se cambian las contraseñas de las cuentas confirmadas. Ejecuta
`terraform test` para comprobar la plantilla y el remitente con AWS simulado.
Consulta `docs/architecture/ifx-pilot-welcome-email.md` para ambas variantes,
vistas previas y orden de publicación. El procedimiento siguiente corresponde
a habilitar por primera vez el envío combinado, no a una actualización visual.

Aplica primero la plantilla de Cognito y comprueba que el enlace apunte al entorno
correcto. Después activa `RTI_DEV_COMBINED_WELCOME=true` en las variables del
entorno `development` de GitHub y publica la aplicación. Las cuentas pendientes de
cambiar la clave reciben el correo de Cognito como invitación completa. Las cuentas
confirmadas reciben la invitación de SES y conservan su clave. Las invitaciones
ya enviadas se mantienen. Para volver al envío anterior, desactiva la variable y
vuelve a desplegar la aplicación antes de cambiar la plantilla de Cognito.

El logo y el CSS se aplican al app client en la interfaz clásica existente.

## Prerrequisitos

- Terraform compatible con la restricción de `versions.tf`.
- Credenciales AWS explícitas para la cuenta de desarrollo.
- Una región y un prefijo de dominio confirmados por el responsable del entorno.

## Validar y aplicar

```powershell
Copy-Item terraform.tfvars.example terraform.tfvars
terraform init
terraform fmt -check -recursive
terraform validate
terraform plan -out rti-vs1-006.tfplan
terraform apply rti-vs1-006.tfplan
terraform output
```

`terraform.tfvars`, los planes y el estado local están ignorados por Git. El lock
file de proveedores sí debe conservarse en el repositorio.

Después de aplicar, un administrador puede crear manualmente un usuario de prueba
en el User Pool desde la consola AWS. El User Pool bloquea el registro público y
Cognito administra cualquier credencial; no deben almacenarse
contraseñas en el repositorio ni en PostgreSQL.

Mapea las salidas a la API y al frontend como se describe en el README raíz. La
URL callback configurada por defecto es `/account`; esa ruta sólo representa la
estructura de UX. Spring Security sigue siendo la frontera de autenticación.

## Correo de invitaciones (RTI-VS1-010)

`ses_sender_email` es opcional. Al definirlo, Terraform crea la identidad de correo
de SES y AWS envía un enlace de verificación al propietario. Después de confirmar
ese enlace, cambia `enable_ses_delivery` a `true`, revisa un segundo plan y aplícalo
para configurar Cognito. La separación en dos pasos evita intentar utilizar una
identidad todavía no verificada. No se incluyen claves AWS ni contraseñas en Terraform.

Para rotar a un correo **ya verificado** sin eliminar la identidad original,
conserva `ses_sender_email` y define `ses_delivery_sender_email` con el correo
nuevo. Terraform consulta esa identidad externa, comprueba su verificación y
actualiza únicamente `email_configuration` del User Pool. La omisión del nuevo
campo conserva el comportamiento anterior. No cambies `ses_sender_email` para
rotar: eso reemplazaría el recurso de identidad administrado. Revisa que el plan
no destruya recursos ni cambie callbacks, usuarios o el app client. Para revertir
el remitente de Cognito, deja `ses_delivery_sender_email = null` y revisa/aplica.

La invitación de la API y el correo de credenciales de Cognito son dos envíos
distintos: la rotación debe actualizar ambos. Para DEV, sigue también el proceso
de `infra/dev/platform/README.md` (IAM, Parameter Store y recarga de la API).

Mantén `INVITATIONS_ENABLED=false` en `.env` hasta que la identidad esté verificada.
En el sandbox de SES, cada destinatario de prueba también debe estar verificado.
El alta de un usuario nuevo genera un correo de credenciales administrado por
Cognito y un correo transaccional de invitación enviado por la API; un usuario ya
confirmado recibe solamente el segundo. `SENT` significa que SES aceptó la solicitud,
no que el destinatario haya recibido o leído el correo.

### Activación segura en desarrollo

1. En `terraform.tfvars`, define `ses_sender_email` con una identidad de prueba que
   controles y conserva `enable_ses_delivery = false`.
2. Ejecuta `terraform plan` y aplica únicamente después de revisar que se crea la
   identidad de correo SES sin reemplazar el User Pool ni el app client.
3. Abre el mensaje de AWS enviado al remitente configurado y confirma la identidad.
4. Si la cuenta continúa en SES sandbox, crea y confirma también la identidad del
   correo que recibirá la invitación de prueba.
5. Cambia `enable_ses_delivery = true`, vuelve a revisar el plan y aplícalo. Este
   segundo paso configura Cognito para usar la identidad ya verificada.
6. Configura el `.env` raíz con `INVITATIONS_ENABLED=true`, región, User Pool,
   remitente verificado, URL web y `AWS_PROFILE=rti-dev`. Reinicia `dev.cmd`.

Antes de cada `apply`, confirma que el perfil AWS corresponde a la cuenta y región
de desarrollo. Nunca confirmes un plan que destruya o reemplace el User Pool,
app client o dominio existentes. Los archivos de plan, estado y variables locales
no se versionan.

### Desactivación

Para detener nuevas invitaciones sin alterar usuarios o datos ya creados, establece
`INVITATIONS_ENABLED=false` y reinicia la API. No es necesario destruir SES ni
Cognito. Una invitación ya persistida conserva su estado e historial.

### Evidencia y transición a un remitente corporativo

El recorrido de desarrollo se validó con una identidad personal controlada y un
destinatario diferente también verificado: Cognito entregó las credenciales, SES
aceptó la invitación y el colaborador completó login y aceptación. Esa identidad
personal es sólo evidencia de integración y no debe convertirse en remitente de un
ambiente compartido o productivo.

Antes de enviar a usuarios externos se debe usar un correo del dominio corporativo
de Refleja Tu Interior, verificar el dominio y su autenticación DNS, solicitar la
salida de SES sandbox y comprobar reputación y entregabilidad. Los mensajes de la
prueba inicial llegaron a spam, por lo que ese trabajo es requisito de preparación
operativa, pero no bloquea el cierre funcional local del 010.

El usuario invitado terminó `CONFIRMED` en Cognito, aunque `email_verified` no quedó
establecido. Debe acordarse si la verificación se realizará administrativamente,
durante la aceptación o mediante un flujo propio de Cognito antes de depender de
recuperación de contraseña por correo.
