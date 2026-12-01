# Recorrido guiado del colaborador

## Especificación aprobada

La vista Actividades se organiza en dimensiones, sesiones y actividades. El orden
es el configurado por el consultor en Contenido, no la fecha límite. El recorrido
incluye únicamente sesiones con fecha individual y contenido no archivado.
Una sesión anterior sin agendar no impide trabajar en otra que sí está agendada.

El flujo es: formulario de actividad 1 → actividad 2 → demás actividades de la
sesión → comentario de cierre → encuesta de cierre → siguiente sesión. Todas
las sesiones agendadas de una dimensión deben cerrarse antes de iniciar la
siguiente dimensión agendada. Enviar un formulario basta para avanzar; no se
requiere aprobación del consultor.

Las dimensiones, sesiones y actividades asignadas que todavía no corresponden
aparecen con título, estado bloqueado y explicación. Sus instrucciones, videos,
objetivos y formularios no se muestran. Las dimensiones y sesiones actuales se
abren inicialmente. «Continuar mi recorrido» abre directamente los niveles y el
paso correspondiente. Después de enviar una actividad también se ofrece
«Continuar al siguiente paso». El cierre pertenece a su sesión y deja de estar
en una lista global separada.

La jerarquía visual utiliza encabezados, separación y fondos suaves en lugar de
marcos anidados. Los formularios integrados de actividades y cierres evitan bordes
exteriores repetidos; se conservan los bordes funcionales de campos y tablas.

## Correcciones y progreso existente

Las solicitudes de cambios generan una sección de atención que muestra dimensión,
sesión, actividad, comentario del consultor y botón para abrir la corrección.
La dimensión también muestra que requiere atención. Una corrección no vuelve
a bloquear otras actividades ya habilitadas: se utiliza la evidencia persistida
de la primera entrega (`submitted_at`), que se conserva al solicitar cambios.
Para cerrar la sesión todavía se exige que sus actividades estén enviadas; una
corrección pendiente debe resolverse antes del cierre. No se reabren sesiones ya
completadas, conforme a las reglas vigentes.

El orden nuevo aplica a participantes existentes sin borrar ni transformar sus
entregas. Una actividad ya enviada sigue consultable y, si tiene una solicitud
de cambios, corregible, aunque tenga predecesores incompletos. Las nuevas entregas
pendientes y los cierres respetan el orden actual. Si se agenda posteriormente
una sesión anterior, las entregas posteriores se conservan; el siguiente paso
pendiente vuelve a evaluarse con la agenda actual.

## Implementación y permisos

`ProgramJourney` calcula la disponibilidad desde la agenda individual visible,
las asignaciones ordenadas y los cierres de sesión. No introduce una migración
ni modifica respuestas existentes. Sus llamadas se realizan después de autorizar
y activar la organización, dentro de la transacción del caso de uso.

- Las actividades propias devuelven `sequenceLocked`, `lockReason` y
  `sessionSequenceLocked`. Un paso bloqueado omite instrucciones, video, objetivo
  y formulario del contrato de consulta del colaborador.
- El backend comprueba nuevamente el orden al enviar un formulario, confirmar
  el comentario y responder un cierre. Los saltos devuelven 409 con
  `ACTIVITY_SEQUENCE_LOCKED` o `SESSION_SEQUENCE_LOCKED`.
- La agenda propia representa los encuentros presenciales y conserva las fechas
  y la información de las sesiones agendadas, independientemente del orden de las
  actividades. No muestra avisos ni estados de bloqueo del recorrido.
- Los recordatorios manuales incluyen únicamente actividades y cierres que la
  persona puede realizar. Las correcciones disponibles continúan incluidas.
- Los enlaces de avisos/correos abren los niveles necesarios de un paso disponible.
  Un enlace a un paso bloqueado no concede acceso al contenido ni a la entrega.

## Validación manual

1. Agendar dos actividades de una sesión, otra sesión de esa dimensión y otra de
   la siguiente dimensión. Verificar títulos y motivos de bloqueo; solo la primera
   actividad debe poder responderse. «Continuar mi recorrido» debe abrirla con un clic.
2. Enviar la primera actividad: la segunda se habilita sin aprobación. Enviar la
   segunda: se presenta el comentario y la encuesta dentro de esa sesión. La sesión
   siguiente se habilita al enviar la encuesta de cierre, no antes.
3. Cerrar las sesiones de la primera dimensión y verificar que se habilita la segunda.
4. Solicitar cambios sobre una actividad enviada antes de cerrar su sesión. Ver el
   aviso y el comentario inmediatamente. Confirmar que otra actividad habilitada
   sigue disponible, que la respuesta anterior se conserva y que el cierre espera
   la corrección.
5. Probar un participante con entregas posteriores existentes y otro con una sesión
   anterior sin agendar. No se deben borrar respuestas ni exigir sesiones sin fecha.
6. Revisar en móvil y mediante enlaces directos de actividades/cierres. Comprobar
   también consulta de entregas completadas, agenda y vista previa de recordatorios.
